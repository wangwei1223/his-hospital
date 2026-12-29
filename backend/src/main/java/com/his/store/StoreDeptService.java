package com.his.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.billing.ChargeService;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.org.Dept;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.store.StoreDocSupport.DocDetail;
import com.his.store.StoreDocSupport.DocForm;
import com.his.store.StoreDocSupport.LotLine;
import com.his.store.StoreEntities.DeptReq;
import com.his.store.StoreEntities.DeptReqItem;
import com.his.store.StoreEntities.Doc;
import com.his.store.StoreEntities.DocItem;
import com.his.store.StoreEntities.Stock;
import com.his.store.StoreEntities.StockLog;
import com.his.store.StoreItems.Item;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 耗材科室领用（MAT-06）。科室不设二级库存：出库审核即计入科室消耗。
 * 申领：科室制单 → 提交给物资库；物资库据此出库（可分多次），可结束剩余。
 * 领用出库（DOUT）：物资库制单（按申领先到期先出自动分配批次，或手工）→ 提交 → 审核（扣批次）→ 科室签收（RECEIVED）或拒收（REFUSED，退回原批次）。
 * 科室退库（DRET）：科室选已签收出库单的明细制单 → 提交 → 物资库接收（加回原批次、冲减消耗）或拒收。
 */
@Service
public class StoreDeptService {
    static final Set<String> TYPES = Set.of(Doc.DOUT, Doc.DRET);
    static final List<String> OPEN = List.of(Doc.DRAFT, Doc.SUBMITTED);
    private static final String KIND = StoreEntities.MATERIAL;
    private final StoreDocSupport sup;
    private final StoreMappers.DeptReqMapper reqs;
    private final StoreMappers.DeptReqItemMapper reqItems;
    private final StoreStockService stock;
    private final StoreItems items;
    private final StoreAccess access;
    private final ChargeService charges;
    private final SeqService seq;

    public StoreDeptService(StoreDocSupport sup, StoreMappers.DeptReqMapper reqs, StoreMappers.DeptReqItemMapper reqItems, StoreStockService stock,
                            StoreItems items, StoreAccess access, ChargeService charges, SeqService seq) {
        this.sup = sup; this.reqs = reqs; this.reqItems = reqItems; this.stock = stock; this.items = items; this.access = access;
        this.charges = charges; this.seq = seq;
    }

    public record ReqLine(String itemCode, String unitType, BigDecimal qty, String remark) {}
    public record ReqForm(Long deptId, Long storeId, String remark, List<ReqLine> lines) {}
    public record ReqVO(Long id, String reqNo, Long storeId, String storeName, Long deptId, String deptName, String status, Integer itemCount,
                        String remark, Long makerId, String makerName, LocalDateTime createdAt, LocalDateTime submittedAt, String closedName,
                        LocalDateTime closedAt, String closeReason, String cancelReason, boolean mine, Integer version) {}
    /** remaining = 申领 − 已出库 − 未审核出库单中；storeQty 库房可用（未过期）。 */
    public record ReqLineVO(Long id, Integer lineNo, String itemCode, String itemName, String itemNameEn, String spec, String unit, String packUnit,
                            BigDecimal packQty, String unitType, BigDecimal qty, BigDecimal baseQty, BigDecimal issuedQty, BigDecimal pendingQty,
                            BigDecimal remaining, BigDecimal storeQty, String remark) {}
    public record ReqDetail(ReqVO req, List<ReqLineVO> lines, List<StoreDocSupport.DocVO> outDocs) {}

    public record RetLine(Long srcItemId, String unitType, BigDecimal qty, String remark) {}
    public record RetForm(Long deptId, String remark, List<RetLine> lines) {}
    /** 可退的领用明细：已签收出库单的行，remaining = 领用 − 已退（已接收）− 退库中（草稿 / 待接收）。 */
    public record Returnable(Long srcItemId, Long docId, String docNo, LocalDateTime receivedAt, Long storeId, String storeName, String itemCode,
                             String itemName, String spec, String unit, String packUnit, BigDecimal packQty, String batchNo, LocalDate expiryDate,
                             BigDecimal baseCost, BigDecimal issuedQty, BigDecimal returnedQty, BigDecimal pendingQty, BigDecimal remaining) {}

    public record ConsumeRow(Long deptId, String deptName, String itemCode, String itemName, String itemNameEn, String spec, String unit, boolean billable,
                             BigDecimal issuedQty, BigDecimal issuedCost, BigDecimal returnedQty, BigDecimal returnedCost, BigDecimal netQty, BigDecimal netCost,
                             BigDecimal chargedQty, BigDecimal chargedAmount, BigDecimal diffQty) {}
    public record ConsumeReport(LocalDate from, LocalDate to, List<ConsumeRow> rows, BigDecimal netCost, BigDecimal chargedAmount, int diffCount) {}

    // ================================================================ 范围

    private boolean storeSide(Long storeId) {
        SessionUser u = CurrentUser.get();
        return u.has("store:dept") && access.allowed(storeId);
    }

    private boolean deptSide(Long deptId) {
        SessionUser u = CurrentUser.get();
        return u.has("material:req") && access.allowed(deptId);
    }

    public List<Dept> consumers() { return access.consumers(); }

    public List<Dept> consumersAll() { return access.allConsumers(); }

    /** 科室申领选品种：启用的耗材。 */
    public List<Item> itemOptions(String keyword) { return items.options(KIND, keyword).stream().filter(i -> i.status() == 1).toList(); }

    public List<StoreAccess.StoreVO> stores() { return access.materialStores(); }

    // ================================================================ 申领单

    DeptReq loadReq(Long id) {
        DeptReq r = id == null ? null : reqs.selectById(id);
        if (r == null) throw BizException.notFound("deptReq");
        return r;
    }

    public PageResult<ReqVO> reqPage(PageQuery q, Long storeId, Long deptId, String status, String keyword, LocalDate from, LocalDate to) {
        if (storeId != null) access.require(storeId, KIND);
        else access.requireConsumer(deptId, true);
        var w = new LambdaQueryWrapper<DeptReq>().eq(storeId != null, DeptReq::getStoreId, storeId).eq(storeId == null, DeptReq::getDeptId, deptId)
                .ge(from != null, DeptReq::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, DeptReq::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .likeRight(keyword != null && !keyword.isBlank(), DeptReq::getReqNo, keyword == null ? null : keyword.trim())
                .orderByDesc(DeptReq::getCreatedAt).orderByDesc(DeptReq::getId);
        if (storeId != null) w.ne(DeptReq::getStatus, StoreEntities.Req.DRAFT);   // 草稿只有科室看得到
        if (status != null && !status.isBlank()) w.in(DeptReq::getStatus, Arrays.asList(status.split(",")));
        return PageResult.of(reqs.selectPage(q.toPage(), w), this::toVO);
    }

    public ReqDetail reqDetail(Long id) {
        DeptReq r = loadReq(id);
        if (!storeSide(r.getStoreId()) && !deptSide(r.getDeptId())) throw new BizException(HttpStatus.FORBIDDEN, "store.noAccess");
        List<DeptReqItem> rows = reqLines(id);
        Map<Long, BigDecimal> pending = pendingByReqItem(id, null);
        Map<String, Item> im = items.map(KIND, rows.stream().map(DeptReqItem::getItemCode).distinct().toList());
        Map<String, BigDecimal> storeQty = new HashMap<>();
        for (DeptReqItem i : rows)
            storeQty.computeIfAbsent(i.getItemCode(), c -> stock.fefo(r.getStoreId(), KIND, c).stream().map(Stock::getQty).reduce(BigDecimal.ZERO, BigDecimal::add));
        boolean closed = StoreEntities.Req.CLOSED.equals(r.getStatus()) || StoreEntities.Req.CANCELLED.equals(r.getStatus());
        List<ReqLineVO> out = rows.stream().map(i -> {
            BigDecimal p = pending.getOrDefault(i.getId(), BigDecimal.ZERO);
            BigDecimal rem = closed ? BigDecimal.ZERO : i.getBaseQty().subtract(i.getIssuedQty()).subtract(p).max(BigDecimal.ZERO);
            Item it = im.get(i.getItemCode());
            return new ReqLineVO(i.getId(), i.getLineNo(), i.getItemCode(), i.getItemName(), it == null ? null : it.nameEn(), i.getSpec(), i.getUnit(),
                    i.getPackUnit(), i.getPackQty(), i.getUnitType(), i.getQty(), i.getBaseQty(), i.getIssuedQty(), p, rem, storeQty.get(i.getItemCode()), i.getRemark());
        }).toList();
        boolean store = storeSide(r.getStoreId());
        List<StoreDocSupport.DocVO> outDocs = sup.docs.selectList(new LambdaQueryWrapper<Doc>().eq(Doc::getReqId, id).eq(Doc::getDocType, Doc.DOUT)
                        .orderByAsc(Doc::getCreatedAt)).stream()
                .filter(d -> store || !List.of(Doc.DRAFT, Doc.SUBMITTED, Doc.CANCELLED).contains(d.getStatus()))
                .map(d -> sup.toVO(d, r.getReqNo())).toList();
        return new ReqDetail(toVO(r), out, outDocs);
    }

    List<DeptReqItem> reqLines(Long reqId) {
        return reqItems.selectList(new LambdaQueryWrapper<DeptReqItem>().eq(DeptReqItem::getReqId, reqId).orderByAsc(DeptReqItem::getLineNo));
    }

    /** 各申领明细在未审核出库单中的数量（excludeDocId 不计）。 */
    Map<Long, BigDecimal> pendingByReqItem(Long reqId, Long excludeDocId) {
        Map<Long, BigDecimal> m = new HashMap<>();
        List<Long> ids = sup.docs.selectList(new LambdaQueryWrapper<Doc>().eq(Doc::getReqId, reqId).eq(Doc::getDocType, Doc.DOUT).in(Doc::getStatus, OPEN)
                .ne(excludeDocId != null, Doc::getId, excludeDocId)).stream().map(Doc::getId).toList();
        if (ids.isEmpty()) return m;
        for (DocItem i : sup.docItems.selectList(new LambdaQueryWrapper<DocItem>().in(DocItem::getDocId, ids)))
            if (i.getReqItemId() != null) m.merge(i.getReqItemId(), i.getBaseQty(), BigDecimal::add);
        return m;
    }

    @Transactional
    public ReqVO createReq(ReqForm f) {
        access.requireConsumer(f.deptId(), true);
        access.requireMaterialStore(f.storeId());
        DeptReq r = new DeptReq();
        r.setReqNo(seq.next("STO_DREQ_NO"));
        r.setStoreId(f.storeId());
        r.setDeptId(f.deptId());
        r.setItemKind(KIND);
        r.setStatus(StoreEntities.Req.DRAFT);
        r.setItemCount(0);
        fillReq(r, f);
        reqs.insert(r);
        writeReqLines(r, f.lines());
        return toVO(reqs.selectById(r.getId()));
    }

    @Transactional
    public ReqVO updateReq(Long id, ReqForm f) {
        DeptReq r = loadReq(id);
        access.requireConsumer(r.getDeptId(), true);
        requireReq(r, StoreEntities.Req.DRAFT);
        if (!r.getDeptId().equals(f.deptId())) throw new BizException("store.storeChangeNotAllowed");
        access.requireMaterialStore(f.storeId());
        r.setStoreId(f.storeId());
        fillReq(r, f);
        if (reqs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        reqItems.delete(new LambdaQueryWrapper<DeptReqItem>().eq(DeptReqItem::getReqId, id));
        writeReqLines(r, f.lines());
        return toVO(reqs.selectById(id));
    }

    private void fillReq(DeptReq r, ReqForm f) {
        r.setRemark(SupplierService.trim(f.remark(), 200));
        SessionUser u = CurrentUser.get();
        r.setMakerId(u.userId());
        r.setMakerName(u.displayName());
    }

    private void writeReqLines(DeptReq r, List<ReqLine> input) {
        List<ReqLine> lines = input == null ? List.of() : input.stream().filter(Objects::nonNull).toList();
        if (lines.isEmpty()) throw new BizException("store.linesRequired");
        if (lines.size() > StoreDocSupport.MAX_LINES) throw new BizException("store.tooManyLines", StoreDocSupport.MAX_LINES);
        Map<String, Item> im = items.map(KIND, lines.stream().map(ReqLine::itemCode).filter(Objects::nonNull).distinct().toList());
        Set<String> seen = new HashSet<>();
        int no = 0;
        for (ReqLine l : lines) {
            Item it = im.get(l.itemCode());
            if (it == null) throw new BizException("catalog.codeNotFound", String.valueOf(l.itemCode()));
            if (it.status() != 1) throw new BizException("store.itemDisabled", it.name());
            if (!seen.add(it.code())) throw new BizException("store.duplicateItem", it.name());
            String unitType = "BASE".equals(l.unitType()) ? "BASE" : "PACK";
            if (l.qty() == null || l.qty().signum() <= 0) throw new BizException("store.qtyPositiveOf", it.name());
            BigDecimal base = l.qty().multiply("PACK".equals(unitType) ? it.packFactor() : BigDecimal.ONE);
            if (base.stripTrailingZeros().scale() > it.qtyDecimals()) throw new BizException("store.qtyPrecision", it.name(), it.qtyDecimals());
            DeptReqItem i = new DeptReqItem();
            i.setReqId(r.getId());
            i.setLineNo(++no);
            i.setItemCode(it.code());
            i.setItemName(it.name());
            i.setSpec(it.spec());
            i.setUnit(it.unit());
            i.setPackUnit(it.packUnit());
            i.setPackQty(it.packQty());
            i.setUnitType(unitType);
            i.setQty(l.qty());
            i.setBaseQty(base);
            i.setIssuedQty(BigDecimal.ZERO);
            i.setRemark(SupplierService.trim(l.remark(), 200));
            reqItems.insert(i);
        }
        DeptReq cur = reqs.selectById(r.getId());
        cur.setItemCount(lines.size());
        if (reqs.updateById(cur) != 1) throw new BizException("error.concurrentUpdate");
    }

    @Transactional
    public ReqVO submitReq(Long id) {
        DeptReq r = loadReq(id);
        access.requireConsumer(r.getDeptId(), true);
        requireReq(r, StoreEntities.Req.DRAFT);
        access.requireMaterialStore(r.getStoreId());
        r.setStatus(StoreEntities.Req.SUBMITTED);
        r.setSubmittedAt(LocalDateTime.now());
        if (reqs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(reqs.selectById(id));
    }

    /** 科室撤回：物资库还没建任何出库单时可撤回为草稿。 */
    @Transactional
    public ReqVO withdrawReq(Long id) {
        DeptReq r = loadReq(id);
        access.requireConsumer(r.getDeptId(), true);
        requireReq(r, StoreEntities.Req.SUBMITTED);
        if (sup.docs.selectCount(new LambdaQueryWrapper<Doc>().eq(Doc::getReqId, id).eq(Doc::getDocType, Doc.DOUT).ne(Doc::getStatus, Doc.CANCELLED)) > 0)
            throw new BizException("store.deptReqHasOut", r.getReqNo());
        r.setStatus(StoreEntities.Req.DRAFT);
        r.setSubmittedAt(null);
        if (reqs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(reqs.selectById(id));
    }

    @Transactional
    public ReqVO cancelReq(Long id, String reason) {
        DeptReq r = loadReq(id);
        access.requireConsumer(r.getDeptId(), true);
        requireReq(r, StoreEntities.Req.DRAFT);
        String why = SupplierService.trim(reason, 200);
        if (why == null) throw new BizException("store.cancelReasonRequired");
        r.setStatus(StoreEntities.Req.CANCELLED);
        r.setCancelReason(why);
        if (reqs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(reqs.selectById(id));
    }

    /** 物资库结束剩余（缺货不再出）。 */
    @Transactional
    public ReqVO closeReq(Long id, String reason) {
        DeptReq r = loadReq(id);
        access.require(r.getStoreId(), KIND);
        requireReq(r, StoreEntities.Req.SUBMITTED, StoreEntities.Req.PARTIAL);
        String why = SupplierService.trim(reason, 200);
        if (why == null) throw new BizException("store.closeReasonRequired");
        if (sup.docs.selectCount(new LambdaQueryWrapper<Doc>().eq(Doc::getReqId, id).eq(Doc::getDocType, Doc.DOUT).in(Doc::getStatus, OPEN)) > 0)
            throw new BizException("store.deptReqHasOpenOut", r.getReqNo());
        r.setStatus(StoreEntities.Req.CLOSED);
        r.setClosedName(CurrentUser.get().displayName());
        r.setClosedAt(LocalDateTime.now());
        r.setCloseReason(why);
        if (reqs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(reqs.selectById(id));
    }

    private DeptReq requireIssuable(Long id) {
        DeptReq r = loadReq(id);
        access.require(r.getStoreId(), KIND);
        requireReq(r, StoreEntities.Req.SUBMITTED, StoreEntities.Req.PARTIAL);
        return r;
    }

    /** 出库审核（正）或科室拒收（负）后更新已出库与申领单状态。 */
    private void issued(Long reqId, Map<Long, BigDecimal> byItem) {
        if (reqId == null || byItem.isEmpty()) return;
        byItem.forEach((itemId, d) -> { if (reqItems.issue(itemId, d) != 1) throw new BizException("error.concurrentUpdate"); });
        DeptReq r = reqs.selectById(reqId);
        if (StoreEntities.Req.CLOSED.equals(r.getStatus()) || StoreEntities.Req.CANCELLED.equals(r.getStatus())) return;
        List<DeptReqItem> rows = reqLines(reqId);
        boolean all = rows.stream().allMatch(i -> i.getIssuedQty().compareTo(i.getBaseQty()) >= 0);
        boolean any = rows.stream().anyMatch(i -> i.getIssuedQty().signum() > 0);
        r.setStatus(all ? StoreEntities.Req.DONE : any ? StoreEntities.Req.PARTIAL : StoreEntities.Req.SUBMITTED);
        if (reqs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
    }

    static void requireReq(DeptReq r, String... statuses) {
        if (!Arrays.asList(statuses).contains(r.getStatus())) throw new BizException("store.statusInvalid", r.getReqNo());
    }

    ReqVO toVO(DeptReq r) {
        Long me = CurrentUser.idOrNull();
        return new ReqVO(r.getId(), r.getReqNo(), r.getStoreId(), access.name(r.getStoreId()), r.getDeptId(), access.deptLabel(r.getDeptId()), r.getStatus(),
                r.getItemCount(), r.getRemark(), r.getMakerId(), r.getMakerName(), r.getCreatedAt(), r.getSubmittedAt(), r.getClosedName(), r.getClosedAt(),
                r.getCloseReason(), r.getCancelReason(), me != null && me.equals(r.getMakerId()), r.getVersion());
    }

    // ================================================================ 单据查询

    /** 物资库一侧：领用出库单 + 已提交的科室退库单；科室一侧：已审核的领用出库单 + 本科室退库单。 */
    public PageResult<StoreDocSupport.DocVO> docPage(PageQuery q, String docType, Long storeId, Long deptId, String status, String keyword,
                                                    LocalDate from, LocalDate to) {
        if (docType != null && !TYPES.contains(docType)) throw new BizException("error.validation", "docType");
        Collection<String> types = docType == null ? TYPES : List.of(docType);
        if (storeId != null) {
            access.require(storeId, KIND);
            return sup.page(q, types, storeId, null, status, keyword, from, to,
                    w -> w.and(x -> x.ne(Doc::getDocType, Doc.DRET).or().notIn(Doc::getStatus, Doc.DRAFT, Doc.CANCELLED)));
        }
        access.requireConsumer(deptId, true);
        return sup.page(q, types, null, deptId, status, keyword, from, to,
                w -> w.and(x -> x.ne(Doc::getDocType, Doc.DOUT).or().notIn(Doc::getStatus, Doc.DRAFT, Doc.SUBMITTED, Doc.CANCELLED)));
    }

    public DocDetail docDetail(Long id) {
        Doc d = sup.load(id, TYPES);
        boolean store = storeSide(d.getStoreId()), dept = deptSide(d.getTargetDeptId());
        if (!store && !dept) throw new BizException(HttpStatus.FORBIDDEN, "store.noAccess");
        if (!store && Doc.DOUT.equals(d.getDocType()) && List.of(Doc.DRAFT, Doc.SUBMITTED, Doc.CANCELLED).contains(d.getStatus()))
            throw new BizException(HttpStatus.FORBIDDEN, "store.noAccess");
        if (!dept && Doc.DRET.equals(d.getDocType()) && List.of(Doc.DRAFT, Doc.CANCELLED).contains(d.getStatus()))
            throw new BizException(HttpStatus.FORBIDDEN, "store.noAccess");
        return sup.detail(d);
    }

    // ================================================================ 领用出库（DOUT）

    @Transactional
    public DocDetail createOut(DocForm f) {
        access.require(f.storeId(), KIND);
        if (f.lines() != null && f.lines().stream().anyMatch(l -> l != null && l.reqItemId() != null)) throw new BizException("store.reqLineWithoutReq");
        Doc d = sup.newDoc(Doc.DOUT, seq.next("STO_DOUT_NO"), f.storeId(), KIND);
        d.setTargetDeptId(access.requireConsumer(f.targetDeptId(), false).getId());
        d.setRemark(SupplierService.trim(f.remark(), 200));
        sup.docs.insert(d);
        sup.writeLotLines(d, f.lines(), false, null);
        return sup.detail(sup.docs.selectById(d.getId()));
    }

    /** 按申领单生成出库草稿：剩余数量按效期先到先出分配到可用批次（扣掉其他未审核单据占用的），库存不够时能出多少出多少。 */
    @Transactional
    public DocDetail issueFromReq(Long reqId) {
        DeptReq r = requireIssuable(reqId);
        Map<Long, BigDecimal> pending = pendingByReqItem(reqId, null);
        List<DeptReqItem> rows = reqLines(reqId);
        Map<String, Item> im = items.map(KIND, rows.stream().map(DeptReqItem::getItemCode).distinct().toList());
        Map<Long, BigDecimal> held = new HashMap<>();
        List<LotLine> lines = new ArrayList<>();
        for (DeptReqItem ri : rows) {
            BigDecimal need = ri.getBaseQty().subtract(ri.getIssuedQty()).subtract(pending.getOrDefault(ri.getId(), BigDecimal.ZERO));
            Item it = im.get(ri.getItemCode());
            if (need.signum() <= 0 || it == null) continue;
            List<Stock> fefo = stock.fefo(r.getStoreId(), KIND, ri.getItemCode());
            held.putAll(sup.pendingByLot(fefo.stream().map(Stock::getId).toList(), null));
            for (Stock lot : fefo) {
                if (need.signum() <= 0) break;
                BigDecimal free = lot.getQty().subtract(held.getOrDefault(lot.getId(), BigDecimal.ZERO));
                if (free.signum() <= 0) continue;
                BigDecimal take = free.min(need);
                BigDecimal f = it.packFactor();
                boolean pack = f.compareTo(BigDecimal.ONE) > 0 && take.remainder(f).signum() == 0;
                lines.add(new LotLine(lot.getId(), pack ? "PACK" : "BASE", pack ? take.divide(f, 0, RoundingMode.UNNECESSARY) : take, ri.getId(), null));
                need = need.subtract(take);
            }
        }
        if (lines.isEmpty()) throw new BizException("store.deptNothingToIssue", r.getReqNo());
        Doc d = sup.newDoc(Doc.DOUT, seq.next("STO_DOUT_NO"), r.getStoreId(), KIND);
        d.setTargetDeptId(r.getDeptId());
        d.setReqId(r.getId());
        sup.docs.insert(d);
        sup.writeLotLines(d, lines, false, null);
        checkAgainstReq(d);
        return sup.detail(sup.docs.selectById(d.getId()));
    }

    @Transactional
    public DocDetail updateOut(Long id, DocForm f) {
        Doc d = outForStore(id);
        StoreDocSupport.requireStatus(d, Doc.DRAFT);
        if (!d.getStoreId().equals(f.storeId())) throw new BizException("store.storeChangeNotAllowed");
        if (d.getReqId() == null) d.setTargetDeptId(access.requireConsumer(f.targetDeptId(), false).getId());
        else if (f.lines() != null && f.lines().stream().anyMatch(l -> l != null && l.reqItemId() == null)) throw new BizException("store.reqLineRequired");
        d.setRemark(SupplierService.trim(f.remark(), 200));
        sup.stampMaker(d);
        sup.save(d);
        sup.replaceLines(d);
        sup.writeLotLines(d, f.lines(), false, null);
        checkAgainstReq(d);
        return sup.detail(sup.docs.selectById(id));
    }

    /** 关联申领单时：品种必须在申领单里，且 本单 + 已出库 + 其他未审核出库 ≤ 申领数量。 */
    private void checkAgainstReq(Doc d) {
        if (d.getReqId() == null) return;
        Map<Long, DeptReqItem> rm = new HashMap<>();
        reqLines(d.getReqId()).forEach(i -> rm.put(i.getId(), i));
        Map<Long, BigDecimal> mine = new HashMap<>();
        for (DocItem i : sup.lines(d.getId())) {
            DeptReqItem ri = rm.get(i.getReqItemId());
            if (ri == null || !ri.getItemCode().equals(i.getItemCode())) throw new BizException("store.deptNotInReq", i.getItemName());
            mine.merge(ri.getId(), i.getBaseQty(), BigDecimal::add);
        }
        Map<Long, BigDecimal> others = pendingByReqItem(d.getReqId(), d.getId());
        for (var e : mine.entrySet()) {
            DeptReqItem ri = rm.get(e.getKey());
            BigDecimal total = e.getValue().add(ri.getIssuedQty()).add(others.getOrDefault(ri.getId(), BigDecimal.ZERO));
            if (total.compareTo(ri.getBaseQty()) > 0)
                throw new BizException("store.deptOverIssue", ri.getItemName(), StoreStockService.fmt(ri.getBaseQty()), ri.getUnit() == null ? "" : ri.getUnit());
        }
    }

    @Transactional
    public DocDetail submitOut(Long id) {
        Doc d = outForStore(id);
        if (d.getReqId() != null) requireIssuable(d.getReqId());
        checkAgainstReq(d);
        sup.submit(d);
        return sup.detail(sup.docs.selectById(id));
    }

    @Transactional public DocDetail withdrawOut(Long id) { Doc d = outForStore(id); sup.withdraw(d); return sup.detail(sup.docs.selectById(id)); }
    @Transactional public DocDetail rejectOut(Long id, String reason) { Doc d = outForStore(id); sup.reject(d, reason); return sup.detail(sup.docs.selectById(id)); }
    @Transactional public DocDetail cancelOut(Long id, String reason) { Doc d = outForStore(id); sup.cancel(d, reason); return sup.detail(sup.docs.selectById(id)); }

    /** 审核：扣批次（计入科室消耗），计入申领已出库，等科室签收。 */
    @Transactional
    public DocDetail reviewOut(Long id) {
        Doc d = outForStore(id);
        if (d.getReqId() != null) { requireIssuable(d.getReqId()); checkAgainstReq(d); }
        sup.markReviewed(d);
        sup.deductLines(d, StockLog.DOUT);
        issued(d.getReqId(), byReqItem(id, BigDecimal.ONE));
        return sup.detail(sup.docs.selectById(id));
    }

    private Doc outForStore(Long id) {
        Doc d = sup.load(id, Set.of(Doc.DOUT));
        access.require(d.getStoreId(), KIND);
        return d;
    }

    private Map<Long, BigDecimal> byReqItem(Long docId, BigDecimal sign) {
        Map<Long, BigDecimal> m = new HashMap<>();
        for (DocItem i : sup.lines(docId)) if (i.getReqItemId() != null) m.merge(i.getReqItemId(), i.getBaseQty().multiply(sign), BigDecimal::add);
        return m;
    }

    /** 科室签收。 */
    @Transactional
    public DocDetail receiveOut(Long id) {
        Doc d = sup.load(id, Set.of(Doc.DOUT));
        access.requireConsumer(d.getTargetDeptId(), true);
        StoreDocSupport.requireStatus(d, Doc.REVIEWED);
        stampReceiver(d, Doc.RECEIVED, null);
        return sup.detail(sup.docs.selectById(id));
    }

    /** 科室拒收：货退回原批次，申领单扣回已出库。 */
    @Transactional
    public DocDetail refuseOut(Long id, String reason) {
        Doc d = sup.load(id, Set.of(Doc.DOUT));
        access.requireConsumer(d.getTargetDeptId(), true);
        StoreDocSupport.requireStatus(d, Doc.REVIEWED);
        stampReceiver(d, Doc.REFUSED, requireReason(reason));
        for (DocItem i : sup.lines(id)) {
            Stock lot = sup.stocks.selectById(i.getStockId());
            if (lot == null) throw BizException.notFound("stockLot");
            stock.change(lot, i.getBaseQty(), StockLog.DOUT_BACK, "DOC", d.getId(), d.getDocNo(), reason);
        }
        issued(d.getReqId(), byReqItem(id, BigDecimal.ONE.negate()));
        return sup.detail(sup.docs.selectById(id));
    }

    private static String requireReason(String reason) {
        String r = SupplierService.trim(reason, 200);
        if (r == null) throw new BizException("store.refuseReasonRequired");
        return r;
    }

    private void stampReceiver(Doc d, String status, String refuseReason) {
        var u = CurrentUser.get();
        d.setStatus(status);
        d.setReceiverId(u.userId());
        d.setReceiverName(u.displayName());
        d.setReceivedAt(LocalDateTime.now());
        d.setRefuseReason(refuseReason);
        sup.save(d);
    }

    // ================================================================ 科室退库（DRET）

    /** 本科室可退的领用明细（已签收的出库单，最近 180 天）。 */
    public List<Returnable> returnable(Long deptId, String keyword) {
        access.requireConsumer(deptId, true);
        List<Doc> outs = sup.docs.selectList(new LambdaQueryWrapper<Doc>().eq(Doc::getDocType, Doc.DOUT).eq(Doc::getTargetDeptId, deptId)
                .eq(Doc::getStatus, Doc.RECEIVED).ge(Doc::getReceivedAt, LocalDateTime.now().minusDays(180)).orderByDesc(Doc::getReceivedAt));
        if (outs.isEmpty()) return List.of();
        Map<Long, Doc> dm = new HashMap<>();
        outs.forEach(o -> dm.put(o.getId(), o));
        List<DocItem> lines = sup.docItems.selectList(new LambdaQueryWrapper<DocItem>().in(DocItem::getDocId, dm.keySet()));
        Map<Long, BigDecimal[]> back = returnedBySrc(lines.stream().map(DocItem::getId).toList(), null);
        String k = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        List<Returnable> out = new ArrayList<>();
        for (DocItem i : lines) {
            BigDecimal[] b = back.getOrDefault(i.getId(), new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            BigDecimal rem = i.getBaseQty().subtract(b[0]).subtract(b[1]);
            if (rem.signum() <= 0) continue;
            Doc o = dm.get(i.getDocId());
            if (!k.isEmpty() && !i.getItemCode().toLowerCase(Locale.ROOT).startsWith(k) && !i.getItemName().toLowerCase(Locale.ROOT).contains(k)
                    && !o.getDocNo().toLowerCase(Locale.ROOT).startsWith(k) && !i.getBatchNo().toLowerCase(Locale.ROOT).contains(k)) continue;
            out.add(new Returnable(i.getId(), o.getId(), o.getDocNo(), o.getReceivedAt(), o.getStoreId(), access.name(o.getStoreId()), i.getItemCode(),
                    i.getItemName(), i.getSpec(), i.getUnit(), i.getPackUnit(), i.getPackQty(), i.getBatchNo(), i.getExpiryDate(), i.getBaseCost(),
                    i.getBaseQty(), b[0], b[1], rem));
        }
        out.sort(Comparator.comparing(Returnable::receivedAt).reversed().thenComparing(Returnable::itemCode));
        return out;
    }

    /** 各领用明细：[已退（已接收）, 退库中（草稿 / 待接收）]；excludeDocId 不计。 */
    private Map<Long, BigDecimal[]> returnedBySrc(Collection<Long> srcIds, Long excludeDocId) {
        Map<Long, BigDecimal[]> m = new HashMap<>();
        if (srcIds.isEmpty()) return m;
        List<DocItem> rows = sup.docItems.selectList(new LambdaQueryWrapper<DocItem>().in(DocItem::getSrcItemId, srcIds));
        if (rows.isEmpty()) return m;
        Map<Long, Doc> dm = new HashMap<>();
        sup.docs.selectByIds(rows.stream().map(DocItem::getDocId).distinct().toList()).forEach(d -> dm.put(d.getId(), d));
        for (DocItem r : rows) {
            Doc d = dm.get(r.getDocId());
            if (d == null || !Doc.DRET.equals(d.getDocType()) || d.getId().equals(excludeDocId)) continue;
            int slot = Doc.RECEIVED.equals(d.getStatus()) ? 0 : OPEN.contains(d.getStatus()) ? 1 : -1;
            if (slot < 0) continue;
            m.computeIfAbsent(r.getSrcItemId(), x -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO})[slot] =
                    m.get(r.getSrcItemId())[slot].add(r.getBaseQty());
        }
        return m;
    }

    @Transactional
    public DocDetail createRet(RetForm f) {
        access.requireConsumer(f.deptId(), true);
        Doc d = sup.newDoc(Doc.DRET, seq.next("STO_DRET_NO"), null, KIND);
        d.setTargetDeptId(f.deptId());
        d.setRemark(SupplierService.trim(f.remark(), 200));
        d.setStoreId(storeOfRet(f.lines()));
        sup.docs.insert(d);
        writeRetLines(d, f.lines());
        return sup.detail(sup.docs.selectById(d.getId()));
    }

    @Transactional
    public DocDetail updateRet(Long id, RetForm f) {
        Doc d = retForDept(id);
        StoreDocSupport.requireStatus(d, Doc.DRAFT);
        if (!d.getTargetDeptId().equals(f.deptId())) throw new BizException("store.storeChangeNotAllowed");
        d.setRemark(SupplierService.trim(f.remark(), 200));
        d.setStoreId(storeOfRet(f.lines()));
        sup.stampMaker(d);
        sup.save(d);
        sup.replaceLines(d);
        writeRetLines(d, f.lines());
        return sup.detail(sup.docs.selectById(id));
    }

    /** 一张退库单只能退回同一个库房。 */
    private Long storeOfRet(List<RetLine> lines) {
        List<Long> ids = lines == null ? List.of() : lines.stream().filter(Objects::nonNull).map(RetLine::srcItemId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) throw new BizException("store.linesRequired");
        Set<Long> docIds = new HashSet<>();
        sup.docItems.selectByIds(ids).forEach(i -> docIds.add(i.getDocId()));
        Set<Long> stores = new HashSet<>();
        if (!docIds.isEmpty()) sup.docs.selectByIds(docIds).forEach(o -> stores.add(o.getStoreId()));
        if (stores.size() != 1) throw new BizException(stores.isEmpty() ? "store.retSourceMissing" : "store.retOneStore");
        return stores.iterator().next();
    }

    private void writeRetLines(Doc d, List<RetLine> input) {
        List<RetLine> lines = input == null ? List.of() : input.stream().filter(Objects::nonNull).toList();
        if (lines.isEmpty()) throw new BizException("store.linesRequired");
        if (lines.size() > StoreDocSupport.MAX_LINES) throw new BizException("store.tooManyLines", StoreDocSupport.MAX_LINES);
        List<Long> srcIds = lines.stream().map(RetLine::srcItemId).filter(Objects::nonNull).distinct().toList();
        Map<Long, DocItem> sm = new HashMap<>();
        if (!srcIds.isEmpty()) sup.docItems.selectByIds(srcIds).forEach(i -> sm.put(i.getId(), i));
        Map<Long, Doc> om = new HashMap<>();
        if (!sm.isEmpty()) sup.docs.selectByIds(sm.values().stream().map(DocItem::getDocId).distinct().toList()).forEach(o -> om.put(o.getId(), o));
        Map<Long, BigDecimal[]> back = returnedBySrc(srcIds, d.getId());
        Map<String, Item> im = items.map(KIND, sm.values().stream().map(DocItem::getItemCode).distinct().toList());
        Set<Long> seen = new HashSet<>();
        BigDecimal cost = BigDecimal.ZERO;
        int no = 0;
        for (RetLine l : lines) {
            DocItem src = sm.get(l.srcItemId());
            Doc o = src == null ? null : om.get(src.getDocId());
            if (o == null || !Doc.DOUT.equals(o.getDocType()) || !d.getTargetDeptId().equals(o.getTargetDeptId())) throw BizException.notFound("deptIssueLine");
            if (!Doc.RECEIVED.equals(o.getStatus())) throw new BizException("store.retNotReceived", o.getDocNo());
            Item it = im.get(src.getItemCode());
            if (it == null) throw new BizException("catalog.codeNotFound", src.getItemCode());
            if (!seen.add(src.getId())) throw new BizException("store.duplicateLine", it.name(), src.getBatchNo());
            String unitType = "PACK".equals(l.unitType()) ? "PACK" : "BASE";
            if (l.qty() == null || l.qty().signum() <= 0) throw new BizException("store.qtyPositiveOf", it.name());
            BigDecimal factor = "PACK".equals(unitType) ? it.packFactor() : BigDecimal.ONE;
            BigDecimal base = l.qty().multiply(factor);
            if (base.stripTrailingZeros().scale() > it.qtyDecimals()) throw new BizException("store.qtyPrecision", it.name(), it.qtyDecimals());
            BigDecimal[] b = back.getOrDefault(src.getId(), new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            BigDecimal left = src.getBaseQty().subtract(b[0]).subtract(b[1]);
            if (base.compareTo(left) > 0)
                throw new BizException("store.overReturn", it.name(), src.getBatchNo(), StoreStockService.fmt(left.max(BigDecimal.ZERO)), it.unit() == null ? "" : it.unit());
            DocItem r = new DocItem();
            r.setDocId(d.getId());
            r.setLineNo(++no);
            r.setItemKind(KIND);
            r.setItemCode(it.code());
            r.setItemName(it.name());
            r.setSpec(it.spec());
            r.setManufacturer(it.manufacturer());
            r.setUnit(it.unit());
            r.setPackUnit(it.packUnit());
            r.setPackQty(it.packQty());
            r.setUnitType(unitType);
            r.setQty(l.qty());
            r.setBaseQty(base);
            r.setBatchNo(src.getBatchNo());
            r.setProduceDate(src.getProduceDate());
            r.setExpiryDate(src.getExpiryDate());
            r.setBaseCost(src.getBaseCost());
            r.setCostPrice(src.getBaseCost().multiply(factor).setScale(4, RoundingMode.HALF_UP));
            r.setCostAmount(base.multiply(src.getBaseCost()).setScale(2, RoundingMode.HALF_UP));
            r.setStockId(src.getStockId());
            r.setSrcItemId(src.getId());
            r.setRemark(SupplierService.trim(l.remark(), 200));
            sup.docItems.insert(r);
            cost = cost.add(r.getCostAmount());
        }
        sup.saveTotals(d.getId(), lines.size(), cost);
    }

    /** 科室提交退库（科室无库存，不动账），等物资库接收。 */
    @Transactional
    public DocDetail submitRet(Long id) {
        Doc d = retForDept(id);
        StoreDocSupport.requireStatus(d, Doc.DRAFT);
        checkRetStillValid(d);
        sup.submit(d);
        return sup.detail(sup.docs.selectById(id));
    }

    @Transactional
    public DocDetail cancelRet(Long id, String reason) {
        Doc d = retForDept(id);
        sup.cancel(d, reason);
        return sup.detail(sup.docs.selectById(id));
    }

    /** 提交 / 接收时再核一次可退数量（并发退库）。 */
    private void checkRetStillValid(Doc d) {
        List<DocItem> rows = sup.lines(d.getId());
        Map<Long, BigDecimal[]> back = returnedBySrc(rows.stream().map(DocItem::getSrcItemId).toList(), d.getId());
        Map<Long, DocItem> sm = new HashMap<>();
        sup.docItems.selectByIds(rows.stream().map(DocItem::getSrcItemId).toList()).forEach(i -> sm.put(i.getId(), i));
        for (DocItem r : rows) {
            DocItem src = sm.get(r.getSrcItemId());
            BigDecimal[] b = back.getOrDefault(r.getSrcItemId(), new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            BigDecimal left = src == null ? BigDecimal.ZERO : src.getBaseQty().subtract(b[0]).subtract(b[1]);
            if (r.getBaseQty().compareTo(left) > 0)
                throw new BizException("store.overReturn", r.getItemName(), r.getBatchNo(), StoreStockService.fmt(left.max(BigDecimal.ZERO)), r.getUnit() == null ? "" : r.getUnit());
        }
    }

    /** 物资库接收：加回原出库批次（冲减科室消耗）。 */
    @Transactional
    public DocDetail receiveRet(Long id) {
        Doc d = sup.load(id, Set.of(Doc.DRET));
        access.require(d.getStoreId(), KIND);
        StoreDocSupport.requireStatus(d, Doc.SUBMITTED);
        checkRetStillValid(d);
        stampReceiver(d, Doc.RECEIVED, null);
        List<DocItem> rows = sup.lines(id);
        var pm = items.retailPrices(KIND, rows.stream().map(DocItem::getItemCode).distinct().toList());
        BigDecimal retail = BigDecimal.ZERO;
        for (DocItem i : rows) {
            Stock lot = sup.stocks.selectById(i.getStockId());
            if (lot == null) throw BizException.notFound("stockLot");
            stock.change(lot, i.getBaseQty(), StockLog.DRET, "DOC", d.getId(), d.getDocNo(), i.getRemark());
            StoreDocSupport.applyRetail(i, pm.get(i.getItemCode()));
            if (sup.docItems.updateById(i) != 1) throw new BizException("error.concurrentUpdate");
            if (i.getRetailAmount() != null) retail = retail.add(i.getRetailAmount());
        }
        Doc cur = sup.docs.selectById(id);
        cur.setRetailAmount(retail);
        sup.save(cur);
        return sup.detail(sup.docs.selectById(id));
    }

    @Transactional
    public DocDetail refuseRet(Long id, String reason) {
        Doc d = sup.load(id, Set.of(Doc.DRET));
        access.require(d.getStoreId(), KIND);
        StoreDocSupport.requireStatus(d, Doc.SUBMITTED);
        stampReceiver(d, Doc.REFUSED, requireReason(reason));
        return sup.detail(sup.docs.selectById(id));
    }

    private Doc retForDept(Long id) {
        Doc d = sup.load(id, Set.of(Doc.DRET));
        access.requireConsumer(d.getTargetDeptId(), true);
        return d;
    }

    // ================================================================ 待办

    public Map<String, Long> storeTodo(Long storeId) {
        access.require(storeId, KIND);
        Map<String, Long> m = new LinkedHashMap<>();
        m.put("reqPending", reqs.selectCount(new LambdaQueryWrapper<DeptReq>().eq(DeptReq::getStoreId, storeId)
                .in(DeptReq::getStatus, StoreEntities.Req.SUBMITTED, StoreEntities.Req.PARTIAL)));
        m.put("outSubmitted", count(Doc.DOUT, Doc.SUBMITTED, storeId, null));
        m.put("retSubmitted", count(Doc.DRET, Doc.SUBMITTED, storeId, null));
        return m;
    }

    public Map<String, Long> deptTodo(Long deptId) {
        access.requireConsumer(deptId, true);
        Map<String, Long> m = new LinkedHashMap<>();
        m.put("toReceive", count(Doc.DOUT, Doc.REVIEWED, null, deptId));
        return m;
    }

    private long count(String type, String status, Long storeId, Long deptId) {
        return sup.docs.selectCount(new LambdaQueryWrapper<Doc>().eq(Doc::getDocType, type).eq(Doc::getStatus, status)
                .eq(storeId != null, Doc::getStoreId, storeId).eq(deptId != null, Doc::getTargetDeptId, deptId));
    }

    // ================================================================ 科室消耗与计费对照

    /**
     * 期间内各科室各耗材：领用（出库审核时间，被拒收的不计）、退库（接收时间）、净消耗，以及计费数量（执行科室，没有则开单科室）。
     * storeId 为空时为数据范围内全部耗材库房，deptId 为空时为全部科室。计费数量不分库房（计费不关联库存）。
     */
    public ConsumeReport consumption(Long storeId, Long deptId, LocalDate from, LocalDate to) {
        if (storeId != null) access.require(storeId, KIND);
        StoreReportService.checkPeriod(from, to);
        List<Long> storeIds = storeId != null ? List.of(storeId) : consumeStores().stream().map(StoreAccess.StoreVO::id).toList();
        if (storeIds.isEmpty()) return new ConsumeReport(from, to, List.of(), BigDecimal.ZERO, BigDecimal.ZERO, 0);
        LocalDateTime f = from.atStartOfDay(), t = to.plusDays(1).atStartOfDay();
        record Key(Long dept, String code) {}
        Map<Key, BigDecimal[]> acc = new LinkedHashMap<>();   // [issuedQty, issuedCost, retQty, retCost, chargedQty, chargedAmount]
        java.util.function.Function<Key, BigDecimal[]> slot = k -> acc.computeIfAbsent(k, x -> zeros(6));
        List<Doc> outs = sup.docs.selectList(new LambdaQueryWrapper<Doc>().eq(Doc::getDocType, Doc.DOUT).in(Doc::getStatus, Doc.REVIEWED, Doc.RECEIVED)
                .in(Doc::getStoreId, storeIds).eq(deptId != null, Doc::getTargetDeptId, deptId)
                .ge(Doc::getReviewedAt, f).lt(Doc::getReviewedAt, t));
        List<Doc> rets = sup.docs.selectList(new LambdaQueryWrapper<Doc>().eq(Doc::getDocType, Doc.DRET).eq(Doc::getStatus, Doc.RECEIVED)
                .in(Doc::getStoreId, storeIds).eq(deptId != null, Doc::getTargetDeptId, deptId)
                .ge(Doc::getReceivedAt, f).lt(Doc::getReceivedAt, t));
        Map<Long, Long> docDept = new HashMap<>();
        outs.forEach(o -> docDept.put(o.getId(), o.getTargetDeptId()));
        rets.forEach(o -> docDept.put(o.getId(), o.getTargetDeptId()));
        Set<Long> retIds = new HashSet<>();
        rets.forEach(o -> retIds.add(o.getId()));
        if (!docDept.isEmpty())
            for (DocItem i : sup.docItems.selectList(new LambdaQueryWrapper<DocItem>().in(DocItem::getDocId, docDept.keySet()))) {
                BigDecimal[] a = slot.apply(new Key(docDept.get(i.getDocId()), i.getItemCode()));
                int o = retIds.contains(i.getDocId()) ? 2 : 0;
                a[o] = a[o].add(i.getBaseQty());
                a[o + 1] = a[o + 1].add(i.getCostAmount());
            }
        for (ChargeService.UsageRow u : charges.usageByDept(KIND, f, t)) {
            if (u.deptId() == null || (deptId != null && !deptId.equals(u.deptId()))) continue;
            BigDecimal[] a = slot.apply(new Key(u.deptId(), u.itemCode()));
            a[4] = a[4].add(u.qty());
            a[5] = a[5].add(u.amount());
        }
        Map<String, Item> im = items.map(KIND, acc.keySet().stream().map(Key::code).distinct().toList());
        Set<String> billable = items.billableMaterials(im.keySet());
        Map<Long, String> names = new HashMap<>();
        List<ConsumeRow> rows = new ArrayList<>();
        BigDecimal netCost = BigDecimal.ZERO, charged = BigDecimal.ZERO;
        int diffs = 0;
        for (var e : acc.entrySet()) {
            BigDecimal[] a = e.getValue();
            Item it = im.get(e.getKey().code());
            boolean bill = billable.contains(e.getKey().code());
            BigDecimal netQ = a[0].subtract(a[2]), netC = a[1].subtract(a[3]);
            BigDecimal diff = bill ? netQ.subtract(a[4]) : null;
            if (diff != null && diff.signum() != 0) diffs++;
            netCost = netCost.add(netC);
            charged = charged.add(a[5]);
            Long dId = e.getKey().dept();
            rows.add(new ConsumeRow(dId, names.computeIfAbsent(dId, access::deptLabel), e.getKey().code(), it == null ? e.getKey().code() : it.name(),
                    it == null ? null : it.nameEn(), it == null ? null : it.spec(), it == null ? null : it.unit(), bill, a[0], a[1], a[2], a[3], netQ, netC,
                    a[4], a[5], diff));
        }
        rows.sort(Comparator.comparing((ConsumeRow r) -> String.valueOf(r.deptName())).thenComparing(ConsumeRow::itemCode));
        return new ConsumeReport(from, to, rows, netCost, charged, diffs);
    }

    /** 统计可选的耗材库房（数据范围内）。 */
    public List<StoreAccess.StoreVO> consumeStores() { return access.materialStores().stream().filter(x -> access.allowed(x.id())).toList(); }

    private static BigDecimal[] zeros(int n) {
        BigDecimal[] a = new BigDecimal[n];
        Arrays.fill(a, BigDecimal.ZERO);
        return a;
    }
}
