package com.his.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.pharmacy.PharmacyAccess;
import com.his.pharmacy.StockService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.store.StoreEntities.Doc;
import com.his.store.StoreEntities.DocItem;
import com.his.store.StoreEntities.Req;
import com.his.store.StoreEntities.ReqItem;
import com.his.store.StoreEntities.Stock;
import com.his.store.StoreItems.Item;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 药房请领单：药房制单 → 提交给药库；药库据此出库（可分多次），出库单审核后计入已出库，药房拒收时扣回。
 * 药房在还没有任何出库单时可撤回；药库可结束剩余部分（缺货不再出）。
 */
@Service
public class StoreReqService {
    static final List<String> OPEN_OUT = List.of(Doc.DRAFT, Doc.SUBMITTED);
    private final StoreMappers.ReqMapper reqs;
    private final StoreMappers.ReqItemMapper reqItems;
    private final StoreMappers.DocMapper docs;
    private final StoreMappers.DocItemMapper docItems;
    private final StoreAccess access;
    private final StoreItems items;
    private final StoreStockService stock;
    private final PharmacyAccess pharmacies;
    private final StockService pharmacyStock;
    private final SeqService seq;

    public StoreReqService(StoreMappers.ReqMapper reqs, StoreMappers.ReqItemMapper reqItems, StoreMappers.DocMapper docs, StoreMappers.DocItemMapper docItems,
                           StoreAccess access, StoreItems items, StoreStockService stock, PharmacyAccess pharmacies, StockService pharmacyStock, SeqService seq) {
        this.reqs = reqs; this.reqItems = reqItems; this.docs = docs; this.docItems = docItems; this.access = access; this.items = items;
        this.stock = stock; this.pharmacies = pharmacies; this.pharmacyStock = pharmacyStock; this.seq = seq;
    }

    public record ReqLine(String drugCode, String unitType, BigDecimal qty, String remark) {}
    public record ReqForm(Long pharmacyId, Long storeId, String remark, List<ReqLine> lines) {}

    public record ReqVO(Long id, String reqNo, Long storeId, String storeName, Long pharmacyId, String pharmacyName, String status, Integer itemCount,
                        String remark, Long makerId, String makerName, LocalDateTime createdAt, LocalDateTime submittedAt, String closedName,
                        LocalDateTime closedAt, String closeReason, String cancelReason, boolean mine, Integer version) {}

    /** pending：未审核出库单中的数量；remaining = 请领 - 已出库 - pending；storeQty：库房可用（未过期）数量；pharmacyQty：药房当前可用。 */
    public record ReqLineVO(Long id, Integer lineNo, String drugCode, String drugName, String spec, String unit, String packUnit, BigDecimal packQty,
                            String unitType, BigDecimal qty, BigDecimal baseQty, BigDecimal issuedQty, BigDecimal pendingQty, BigDecimal remaining,
                            BigDecimal storeQty, BigDecimal pharmacyQty, String remark) {}

    public record ReqDetail(ReqVO req, List<ReqLineVO> lines, List<StoreDocSupport.DocVO> outDocs) {}

    // ---------------------------------------------------------------- 权限范围

    /** 药房一侧（有请领权限且能操作该药房）或库房一侧（有出库权限且能操作该库房）。 */
    void requireView(Req r) {
        SessionUser u = CurrentUser.get();
        if (u.has("store:out") && access.allowed(r.getStoreId())) return;
        if (u.has("pharmacy:req") && pharmacies.allowed(r.getPharmacyId())) return;
        throw new BizException(HttpStatus.FORBIDDEN, "store.noAccess");
    }

    Req load(Long id) {
        Req r = id == null ? null : reqs.selectById(id);
        if (r == null) throw BizException.notFound("storeReq");
        return r;
    }

    // ---------------------------------------------------------------- 查询

    public PageResult<ReqVO> page(PageQuery q, Long storeId, Long pharmacyId, String status, String keyword, LocalDate from, LocalDate to) {
        if (storeId != null) access.require(storeId);
        else pharmacies.require(pharmacyId);
        var w = new LambdaQueryWrapper<Req>().eq(storeId != null, Req::getStoreId, storeId).eq(storeId == null, Req::getPharmacyId, pharmacyId)
                .ge(from != null, Req::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, Req::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .likeRight(keyword != null && !keyword.isBlank(), Req::getReqNo, keyword == null ? null : keyword.trim())
                .orderByDesc(Req::getCreatedAt).orderByDesc(Req::getId);
        if (storeId != null) w.ne(Req::getStatus, Req.DRAFT);   // 草稿只有药房看得到
        if (status != null && !status.isBlank()) w.in(Req::getStatus, Arrays.asList(status.split(",")));
        return PageResult.of(reqs.selectPage(q.toPage(), w), this::toVO);
    }

    public ReqDetail detail(Long id, StoreDocSupport support) {
        Req r = load(id);
        requireView(r);
        List<ReqItem> rows = lines(id);
        Map<Long, BigDecimal> pending = pendingByItem(id, null);
        List<String> codes = rows.stream().map(ReqItem::getDrugCode).distinct().toList();
        Map<String, BigDecimal> storeQty = new HashMap<>();
        for (String c : codes) storeQty.put(c, stock.fefo(r.getStoreId(), StoreEntities.DRUG, c).stream().map(Stock::getQty).reduce(BigDecimal.ZERO, BigDecimal::add));
        Map<String, BigDecimal> pharmQty = pharmacies.allowed(r.getPharmacyId()) ? pharmacyStock.available(r.getPharmacyId(), codes) : Map.of();
        List<ReqLineVO> out = rows.stream().map(i -> {
            BigDecimal p = pending.getOrDefault(i.getId(), BigDecimal.ZERO);
            BigDecimal rem = i.getBaseQty().subtract(i.getIssuedQty()).subtract(p).max(BigDecimal.ZERO);
            if (Req.CLOSED.equals(r.getStatus()) || Req.CANCELLED.equals(r.getStatus())) rem = BigDecimal.ZERO;
            return new ReqLineVO(i.getId(), i.getLineNo(), i.getDrugCode(), i.getDrugName(), i.getSpec(), i.getUnit(), i.getPackUnit(), i.getPackQty(),
                    i.getUnitType(), i.getQty(), i.getBaseQty(), i.getIssuedQty(), p, rem, storeQty.get(i.getDrugCode()), pharmQty.get(i.getDrugCode()), i.getRemark());
        }).toList();
        List<StoreDocSupport.DocVO> outDocs = docs.selectList(new LambdaQueryWrapper<Doc>().eq(Doc::getReqId, id).orderByAsc(Doc::getCreatedAt))
                .stream().map(d -> support.toVO(d, r.getReqNo())).toList();
        return new ReqDetail(toVO(r), out, outDocs);
    }

    List<ReqItem> lines(Long reqId) {
        return reqItems.selectList(new LambdaQueryWrapper<ReqItem>().eq(ReqItem::getReqId, reqId).orderByAsc(ReqItem::getLineNo));
    }

    /** 各请领明细在未审核出库单（草稿 / 待审核）中的数量；excludeDocId 不计入（修改出库单时排除自身）。 */
    Map<Long, BigDecimal> pendingByItem(Long reqId, Long excludeDocId) {
        Map<Long, BigDecimal> m = new HashMap<>();
        List<Long> docIds = docs.selectList(new LambdaQueryWrapper<Doc>().eq(Doc::getReqId, reqId).in(Doc::getStatus, OPEN_OUT)
                .ne(excludeDocId != null, Doc::getId, excludeDocId)).stream().map(Doc::getId).toList();
        if (docIds.isEmpty()) return m;
        for (DocItem i : docItems.selectList(new LambdaQueryWrapper<DocItem>().in(DocItem::getDocId, docIds)))
            if (i.getReqItemId() != null) m.merge(i.getReqItemId(), i.getBaseQty(), BigDecimal::add);
        return m;
    }

    // ---------------------------------------------------------------- 药房：制单

    @Transactional
    public ReqVO create(ReqForm f) {
        pharmacies.require(f.pharmacyId());
        access.requireDrugStore(f.storeId());
        Req r = new Req();
        r.setReqNo(seq.next("STO_REQ_NO"));
        r.setStoreId(f.storeId());
        r.setPharmacyId(f.pharmacyId());
        r.setStatus(Req.DRAFT);
        r.setItemCount(0);
        fill(r, f);
        reqs.insert(r);
        writeLines(r, f.lines());
        return toVO(reqs.selectById(r.getId()));
    }

    @Transactional
    public ReqVO update(Long id, ReqForm f) {
        Req r = load(id);
        pharmacies.require(r.getPharmacyId());
        requireStatus(r, Req.DRAFT);
        if (!r.getPharmacyId().equals(f.pharmacyId())) throw new BizException("store.storeChangeNotAllowed");
        access.requireDrugStore(f.storeId());
        r.setStoreId(f.storeId());
        fill(r, f);
        if (reqs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        reqItems.delete(new LambdaQueryWrapper<ReqItem>().eq(ReqItem::getReqId, id));
        writeLines(r, f.lines());
        return toVO(reqs.selectById(id));
    }

    private void fill(Req r, ReqForm f) {
        r.setRemark(SupplierService.trim(f.remark(), 200));
        SessionUser u = CurrentUser.get();
        r.setMakerId(u.userId());
        r.setMakerName(u.displayName());
    }

    private void writeLines(Req r, List<ReqLine> input) {
        List<ReqLine> lines = input == null ? List.of() : input.stream().filter(Objects::nonNull).toList();
        if (lines.isEmpty()) throw new BizException("store.linesRequired");
        if (lines.size() > StoreDocSupport.MAX_LINES) throw new BizException("store.tooManyLines", StoreDocSupport.MAX_LINES);
        Map<String, Item> im = items.map(StoreEntities.DRUG, lines.stream().map(ReqLine::drugCode).filter(Objects::nonNull).distinct().toList());
        Set<String> seen = new HashSet<>();
        int no = 0;
        for (ReqLine l : lines) {
            Item it = im.get(l.drugCode());
            if (it == null) throw new BizException("catalog.codeNotFound", String.valueOf(l.drugCode()));
            if (it.status() != 1) throw new BizException("store.itemDisabled", it.name());
            if (!seen.add(it.code())) throw new BizException("store.duplicateItem", it.name());
            String unitType = "BASE".equals(l.unitType()) ? "BASE" : "PACK";
            if (l.qty() == null || l.qty().signum() <= 0) throw new BizException("store.qtyPositiveOf", it.name());
            BigDecimal base = l.qty().multiply("PACK".equals(unitType) ? it.packFactor() : BigDecimal.ONE);
            if (base.stripTrailingZeros().scale() > it.qtyDecimals()) throw new BizException("store.qtyPrecision", it.name(), it.qtyDecimals());
            ReqItem i = new ReqItem();
            i.setReqId(r.getId());
            i.setLineNo(++no);
            i.setDrugCode(it.code());
            i.setDrugName(it.name());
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
        Req cur = reqs.selectById(r.getId());
        cur.setItemCount(lines.size());
        if (reqs.updateById(cur) != 1) throw new BizException("error.concurrentUpdate");
    }

    @Transactional
    public ReqVO submit(Long id) {
        Req r = load(id);
        pharmacies.require(r.getPharmacyId());
        requireStatus(r, Req.DRAFT);
        access.requireDrugStore(r.getStoreId());
        r.setStatus(Req.SUBMITTED);
        r.setSubmittedAt(LocalDateTime.now());
        if (reqs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(reqs.selectById(id));
    }

    /** 药房撤回：药库还没建任何出库单时可以撤回为草稿。 */
    @Transactional
    public ReqVO withdraw(Long id) {
        Req r = load(id);
        pharmacies.require(r.getPharmacyId());
        requireStatus(r, Req.SUBMITTED);
        if (docs.selectCount(new LambdaQueryWrapper<Doc>().eq(Doc::getReqId, id).ne(Doc::getStatus, Doc.CANCELLED)) > 0)
            throw new BizException("store.reqHasOut", r.getReqNo());
        r.setStatus(Req.DRAFT);
        r.setSubmittedAt(null);
        if (reqs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(reqs.selectById(id));
    }

    @Transactional
    public ReqVO cancel(Long id, String reason) {
        Req r = load(id);
        pharmacies.require(r.getPharmacyId());
        requireStatus(r, Req.DRAFT);
        String why = SupplierService.trim(reason, 200);
        if (why == null) throw new BizException("store.cancelReasonRequired");
        r.setStatus(Req.CANCELLED);
        r.setCancelReason(why);
        if (reqs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(reqs.selectById(id));
    }

    // ---------------------------------------------------------------- 药库：结束剩余

    @Transactional
    public ReqVO close(Long id, String reason) {
        Req r = load(id);
        access.require(r.getStoreId());
        requireStatus(r, Req.SUBMITTED, Req.PARTIAL);
        String why = SupplierService.trim(reason, 200);
        if (why == null) throw new BizException("store.closeReasonRequired");
        if (docs.selectCount(new LambdaQueryWrapper<Doc>().eq(Doc::getReqId, id).in(Doc::getStatus, OPEN_OUT)) > 0)
            throw new BizException("store.reqHasOpenOut", r.getReqNo());
        r.setStatus(Req.CLOSED);
        r.setClosedName(CurrentUser.get().displayName());
        r.setClosedAt(LocalDateTime.now());
        r.setCloseReason(why);
        if (reqs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(reqs.selectById(id));
    }

    // ---------------------------------------------------------------- 出库单联动

    /** 出库单可以引用的请领单：已提交或部分出库。 */
    Req requireIssuable(Long id) {
        Req r = load(id);
        access.require(r.getStoreId());
        requireStatus(r, Req.SUBMITTED, Req.PARTIAL);
        return r;
    }

    /** 出库审核（delta > 0）或药房拒收（delta < 0）后更新已出库数量与请领单状态。 */
    void issued(Long reqId, Map<Long, BigDecimal> byItem) {
        if (reqId == null || byItem.isEmpty()) return;
        byItem.forEach((itemId, d) -> { if (reqItems.issue(itemId, d) != 1) throw new BizException("error.concurrentUpdate"); });
        Req r = reqs.selectById(reqId);
        if (Req.CLOSED.equals(r.getStatus()) || Req.CANCELLED.equals(r.getStatus())) return;
        List<ReqItem> rows = lines(reqId);
        boolean all = rows.stream().allMatch(i -> i.getIssuedQty().compareTo(i.getBaseQty()) >= 0);
        boolean any = rows.stream().anyMatch(i -> i.getIssuedQty().signum() > 0);
        r.setStatus(all ? Req.DONE : any ? Req.PARTIAL : Req.SUBMITTED);
        if (reqs.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
    }

    /** 库房待处理的请领单数（已提交 / 部分出库）。 */
    long countForStore(Long storeId) {
        return reqs.selectCount(new LambdaQueryWrapper<Req>().eq(Req::getStoreId, storeId).in(Req::getStatus, Req.SUBMITTED, Req.PARTIAL));
    }

    static void requireStatus(Req r, String... statuses) {
        if (!Arrays.asList(statuses).contains(r.getStatus())) throw new BizException("store.statusInvalid", r.getReqNo());
    }

    ReqVO toVO(Req r) {
        Long me = CurrentUser.idOrNull();
        return new ReqVO(r.getId(), r.getReqNo(), r.getStoreId(), access.name(r.getStoreId()), r.getPharmacyId(), access.deptLabel(r.getPharmacyId()),
                r.getStatus(), r.getItemCount(), r.getRemark(), r.getMakerId(), r.getMakerName(), r.getCreatedAt(), r.getSubmittedAt(),
                r.getClosedName(), r.getClosedAt(), r.getCloseReason(), r.getCancelReason(), me != null && me.equals(r.getMakerId()), r.getVersion());
    }
}
