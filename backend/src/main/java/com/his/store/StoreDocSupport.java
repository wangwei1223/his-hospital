package com.his.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.Price;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.org.DeptService;
import com.his.security.CurrentUser;
import com.his.store.StoreEntities.Doc;
import com.his.store.StoreEntities.DocItem;
import com.his.store.StoreEntities.Stock;
import com.his.store.StoreItems.Item;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/** 出库 / 退库 / 退供应商 / 报损单据的公共部分：查询、按批次建明细、流转、视图。 */
@Component
public class StoreDocSupport {
    static final int MAX_LINES = 200;
    final StoreMappers.DocMapper docs;
    final StoreMappers.DocItemMapper docItems;
    final StoreMappers.StockMapper stocks;
    final StoreMappers.ReqMapper reqs;
    final StoreMappers.DeptReqMapper dreqs;
    final StoreAccess access;
    final StoreItems items;
    final StoreStockService stock;
    final DeptService depts;

    public StoreDocSupport(StoreMappers.DocMapper docs, StoreMappers.DocItemMapper docItems, StoreMappers.StockMapper stocks, StoreMappers.ReqMapper reqs,
                           StoreMappers.DeptReqMapper dreqs, StoreAccess access, StoreItems items, StoreStockService stock, DeptService depts) {
        this.docs = docs; this.docItems = docItems; this.stocks = stocks; this.reqs = reqs; this.dreqs = dreqs; this.access = access; this.items = items;
        this.stock = stock; this.depts = depts;
    }

    /** 按库房批次录入的一行（出库 / 退供应商 / 报损）。 */
    public record LotLine(Long stockId, String unitType, BigDecimal qty, Long reqItemId, String remark) {}
    public record DocForm(Long storeId, String itemKind, Long supplierId, Long targetDeptId, String reasonCode, String remark, List<LotLine> lines) {}

    public record DocVO(Long id, String docNo, String docType, Long storeId, String storeName, String itemKind, Long supplierId, String supplierName,
                        Long targetDeptId, String targetDeptName, Long reqId, String reqNo, String reasonCode, Integer itemCount,
                        BigDecimal costAmount, BigDecimal retailAmount, String status, String remark, Long makerId, String makerName,
                        LocalDateTime createdAt, LocalDateTime submittedAt, String reviewerName, LocalDateTime reviewedAt, String rejectReason,
                        String cancelReason, String receiverName, LocalDateTime receivedAt, String refuseReason, boolean mine, Integer version) {}

    public record LineVO(Long id, Integer lineNo, String itemCode, String itemName, String spec, String manufacturer, String unit, String packUnit,
                         BigDecimal packQty, String unitType, BigDecimal qty, BigDecimal baseQty, String batchNo, LocalDate produceDate,
                         LocalDate expiryDate, String expiryState, BigDecimal costPrice, BigDecimal baseCost, BigDecimal costAmount,
                         BigDecimal retailPrice, BigDecimal retailAmount, Long stockId, Long srcLotId, Long reqItemId, BigDecimal lotQty, String remark,
                         Long srcItemId) {}

    public record DocDetail(DocVO doc, List<LineVO> lines) {}

    // ---------------------------------------------------------------- 查询

    Doc load(Long id, Set<String> types) {
        Doc d = id == null ? null : docs.selectById(id);
        if (d == null || !types.contains(d.getDocType())) throw BizException.notFound("storeDoc");
        return d;
    }

    List<DocItem> lines(Long docId) {
        return docItems.selectList(new LambdaQueryWrapper<DocItem>().eq(DocItem::getDocId, docId).orderByAsc(DocItem::getLineNo));
    }

    /** 列表：按库房（storeId）或按对方部门（targetDeptId）查。 */
    PageResult<DocVO> page(PageQuery q, Collection<String> types, Long storeId, Long targetDeptId, String status, String keyword, LocalDate from, LocalDate to,
                           java.util.function.Consumer<LambdaQueryWrapper<Doc>> extra) {
        var w = new LambdaQueryWrapper<Doc>().in(Doc::getDocType, types)
                .eq(storeId != null, Doc::getStoreId, storeId).eq(targetDeptId != null, Doc::getTargetDeptId, targetDeptId)
                .ge(from != null, Doc::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, Doc::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(Doc::getCreatedAt).orderByDesc(Doc::getId);
        if (status != null && !status.isBlank()) w.in(Doc::getStatus, Arrays.asList(status.split(",")));
        if (extra != null) extra.accept(w);
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            w.and(x -> x.likeRight(Doc::getDocNo, k).or().like(Doc::getSupplierName, k));
        }
        var page = docs.selectPage(q.toPage(), w);
        Map<Long, String> reqNos = reqNos(page.getRecords().stream().map(Doc::getReqId).filter(Objects::nonNull).toList());
        return PageResult.of(page, d -> toVO(d, reqNos.get(d.getReqId())));
    }

    DocDetail detail(Doc d) {
        List<DocItem> rows = lines(d.getId());
        boolean live = Doc.DRAFT.equals(d.getStatus()) || Doc.SUBMITTED.equals(d.getStatus());
        Map<String, Price> pm = live ? items.retailPrices(d.getItemKind(), rows.stream().map(DocItem::getItemCode).distinct().toList()) : Map.of();
        Map<Long, BigDecimal> lotQty = new HashMap<>();
        if (live) {
            List<Long> ids = rows.stream().map(DocItem::getStockId).filter(Objects::nonNull).distinct().toList();
            if (!ids.isEmpty()) stocks.selectByIds(ids).forEach(s -> lotQty.put(s.getId(), s.getQty()));
        }
        BigDecimal retail = BigDecimal.ZERO;
        List<LineVO> out = new ArrayList<>();
        for (DocItem r : rows) {
            if (live) applyRetail(r, pm.get(r.getItemCode()));
            if (r.getRetailAmount() != null) retail = retail.add(r.getRetailAmount());
            out.add(lineVO(r, lotQty.get(r.getStockId())));
        }
        DocVO vo = toVO(d, d.getReqId() == null ? null : reqNos(List.of(d.getReqId())).get(d.getReqId()));
        if (live) vo = withRetail(vo, retail);
        return new DocDetail(vo, out);
    }

    // ---------------------------------------------------------------- 制单（按库房批次）

    Doc newDoc(String type, String seqNo, Long storeId, String kind) {
        Doc d = new Doc();
        d.setDocNo(seqNo);
        d.setDocType(type);
        d.setStoreId(storeId);
        d.setItemKind(kind);
        d.setStatus(Doc.DRAFT);
        d.setItemCount(0);
        d.setCostAmount(BigDecimal.ZERO);
        d.setRetailAmount(BigDecimal.ZERO);
        stampMaker(d);
        return d;
    }

    void stampMaker(Doc d) {
        var u = CurrentUser.get();
        d.setMakerId(u.userId());
        d.setMakerName(u.displayName());
    }

    /** 校验并写按批次录入的明细（allowExpired：报损、退供应商可以选过期批次），再把合计写回单据。 */
    void writeLotLines(Doc d, List<LotLine> input, boolean allowExpired, Long requireSupplierId) {
        List<LotLine> lines = input == null ? List.of() : input.stream().filter(Objects::nonNull).toList();
        if (lines.isEmpty()) throw new BizException("store.linesRequired");
        if (lines.size() > MAX_LINES) throw new BizException("store.tooManyLines", MAX_LINES);
        List<Long> ids = lines.stream().map(LotLine::stockId).filter(Objects::nonNull).distinct().toList();
        Map<Long, Stock> lm = new HashMap<>();
        if (!ids.isEmpty()) stocks.selectByIds(ids).forEach(s -> lm.put(s.getId(), s));
        Map<String, Item> im = items.map(d.getItemKind(), lm.values().stream().map(Stock::getItemCode).distinct().toList());
        Set<Long> seen = new HashSet<>();
        Map<Long, BigDecimal> held = pendingByLot(lm.keySet(), d.getId());
        BigDecimal cost = BigDecimal.ZERO;
        int no = 0;
        for (LotLine l : lines) {
            Stock lot = lm.get(l.stockId());
            if (lot == null || !lot.getStoreId().equals(d.getStoreId()) || !lot.getItemKind().equals(d.getItemKind())) throw BizException.notFound("stockLot");
            Item it = im.get(lot.getItemCode());
            if (it == null) throw new BizException("catalog.codeNotFound", lot.getItemCode());
            if (!seen.add(lot.getId())) throw new BizException("store.duplicateLine", it.name(), lot.getBatchNo());
            if (requireSupplierId != null && !requireSupplierId.equals(lot.getSupplierId())) throw new BizException("store.lotNotFromSupplier", it.name(), lot.getBatchNo());
            DocItem r = lotLine(d, lot, it, l.unitType(), l.qty(), ++no, allowExpired);
            BigDecimal h = held.getOrDefault(lot.getId(), BigDecimal.ZERO);
            if (h.signum() > 0 && r.getBaseQty().compareTo(lot.getQty().subtract(h)) > 0)
                throw new BizException("store.lotHeld", it.name(), lot.getBatchNo(), StoreStockService.fmt(lot.getQty().subtract(h).max(BigDecimal.ZERO)),
                        StoreStockService.fmt(h), it.unit() == null ? "" : it.unit());
            r.setReqItemId(l.reqItemId());
            r.setRemark(SupplierService.trim(l.remark(), 200));
            docItems.insert(r);
            cost = cost.add(r.getCostAmount());
        }
        saveTotals(d.getId(), lines.size(), cost);
    }

    /** 各批次被其他未审核单据（出库 / 退供应商 / 报损的草稿与待审核）占用的数量；excludeDocId 不计。 */
    Map<Long, BigDecimal> pendingByLot(Collection<Long> stockIds, Long excludeDocId) {
        Map<Long, BigDecimal> m = new HashMap<>();
        if (stockIds.isEmpty()) return m;
        List<Long> open = docs.selectList(new LambdaQueryWrapper<Doc>().in(Doc::getDocType, Doc.OUT, Doc.SRET, Doc.LOSS, Doc.DOUT)
                .in(Doc::getStatus, Doc.DRAFT, Doc.SUBMITTED).ne(excludeDocId != null, Doc::getId, excludeDocId)).stream().map(Doc::getId).toList();
        if (open.isEmpty()) return m;
        for (DocItem i : docItems.selectList(new LambdaQueryWrapper<DocItem>().in(DocItem::getDocId, open).in(DocItem::getStockId, stockIds)))
            m.merge(i.getStockId(), i.getBaseQty(), BigDecimal::add);
        return m;
    }

    DocItem lotLine(Doc d, Stock lot, Item it, String unitTypeIn, BigDecimal qty, int no, boolean allowExpired) {
        String unitType = "PACK".equals(unitTypeIn) ? "PACK" : "BASE";
        if (qty == null || qty.signum() <= 0) throw new BizException("store.qtyPositiveOf", it.name());
        BigDecimal factor = "PACK".equals(unitType) ? it.packFactor() : BigDecimal.ONE;
        BigDecimal base = qty.multiply(factor);
        if (base.stripTrailingZeros().scale() > it.qtyDecimals()) throw new BizException("store.qtyPrecision", it.name(), it.qtyDecimals());
        if (base.compareTo(lot.getQty()) > 0) throw new BizException("store.stockNotEnough", it.name(), lot.getBatchNo(), StoreStockService.fmt(lot.getQty()), it.unit());
        if (!allowExpired && lot.getExpiryDate() != null && !lot.getExpiryDate().isAfter(LocalDate.now()))
            throw new BizException("store.lotExpired", it.name(), lot.getBatchNo());
        DocItem r = new DocItem();
        r.setDocId(d.getId());
        r.setLineNo(no);
        r.setItemKind(d.getItemKind());
        r.setItemCode(it.code());
        r.setItemName(it.name());
        r.setSpec(it.spec());
        r.setManufacturer(it.manufacturer());
        r.setUnit(it.unit());
        r.setPackUnit(it.packUnit());
        r.setPackQty(it.packQty());
        r.setUnitType(unitType);
        r.setQty(qty);
        r.setBaseQty(base);
        r.setBatchNo(lot.getBatchNo());
        r.setProduceDate(lot.getProduceDate());
        r.setExpiryDate(lot.getExpiryDate());
        r.setBaseCost(lot.getCostPrice());
        r.setCostPrice(lot.getCostPrice().multiply(factor).setScale(4, RoundingMode.HALF_UP));
        r.setCostAmount(base.multiply(lot.getCostPrice()).setScale(2, RoundingMode.HALF_UP));
        r.setStockId(lot.getId());
        return r;
    }

    void saveTotals(Long docId, int count, BigDecimal cost) {
        Doc cur = docs.selectById(docId);
        cur.setItemCount(count);
        cur.setCostAmount(cost);
        cur.setRetailAmount(BigDecimal.ZERO);
        if (docs.updateById(cur) != 1) throw new BizException("error.concurrentUpdate");
    }

    void replaceLines(Doc d) {
        docItems.delete(new LambdaQueryWrapper<DocItem>().eq(DocItem::getDocId, d.getId()));
    }

    // ---------------------------------------------------------------- 流转

    static void requireStatus(Doc d, String... statuses) {
        if (!Arrays.asList(statuses).contains(d.getStatus())) throw new BizException("store.statusInvalid", d.getDocNo());
    }

    static void requireNotMaker(Doc d) {
        if (Objects.equals(d.getMakerId(), CurrentUser.get().userId())) throw new BizException(HttpStatus.FORBIDDEN, "store.reviewerIsMaker");
    }

    void save(Doc d) {
        if (docs.updateById(d) != 1) throw new BizException("error.concurrentUpdate");
    }

    void submit(Doc d) {
        requireStatus(d, Doc.DRAFT);
        d.setStatus(Doc.SUBMITTED);
        d.setSubmittedAt(LocalDateTime.now());
        save(d);
    }

    void withdraw(Doc d) {
        requireStatus(d, Doc.SUBMITTED);
        if (!Objects.equals(d.getMakerId(), CurrentUser.get().userId())) throw new BizException(HttpStatus.FORBIDDEN, "store.onlyMakerWithdraw");
        d.setStatus(Doc.DRAFT);
        d.setSubmittedAt(null);
        save(d);
    }

    void reject(Doc d, String reason) {
        requireStatus(d, Doc.SUBMITTED);
        requireNotMaker(d);
        String r = SupplierService.trim(reason, 200);
        if (r == null) throw new BizException("store.rejectReasonRequired");
        d.setStatus(Doc.DRAFT);
        d.setSubmittedAt(null);
        d.setRejectReason(r);
        save(d);
    }

    void cancel(Doc d, String reason) {
        requireStatus(d, Doc.DRAFT);
        String r = SupplierService.trim(reason, 200);
        if (r == null) throw new BizException("store.cancelReasonRequired");
        d.setStatus(Doc.CANCELLED);
        d.setCancelReason(r);
        save(d);
    }

    /** 审核：先改状态（乐观锁防重复审核）。 */
    void markReviewed(Doc d) {
        requireStatus(d, Doc.SUBMITTED);
        requireNotMaker(d);
        var u = CurrentUser.get();
        d.setStatus(Doc.REVIEWED);
        d.setReviewerId(u.userId());
        d.setReviewerName(u.displayName());
        d.setReviewedAt(LocalDateTime.now());
        d.setRejectReason(null);
        save(d);
    }

    /** 审核时逐行从批次扣减并定零售额。 */
    void deductLines(Doc d, String changeType) {
        List<DocItem> rows = lines(d.getId());
        Map<String, Price> pm = items.retailPrices(d.getItemKind(), rows.stream().map(DocItem::getItemCode).distinct().toList());
        BigDecimal retail = BigDecimal.ZERO;
        for (DocItem r : rows) {
            Stock lot = stocks.selectById(r.getStockId());
            if (lot == null) throw BizException.notFound("stockLot");
            stock.change(lot, r.getBaseQty().negate(), changeType, "DOC", d.getId(), d.getDocNo(), r.getRemark());
            applyRetail(r, pm.get(r.getItemCode()));
            if (docItems.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
            if (r.getRetailAmount() != null) retail = retail.add(r.getRetailAmount());
        }
        Doc cur = docs.selectById(d.getId());
        cur.setRetailAmount(retail);
        save(cur);
    }

    // ---------------------------------------------------------------- 视图

    static void applyRetail(DocItem r, Price p) {
        if (p == null || p.getUnitPrice() == null) { r.setRetailPrice(null); r.setRetailAmount(null); return; }
        r.setRetailPrice(p.getUnitPrice());
        BigDecimal amt = "PACK".equals(r.getUnitType()) && p.getPackPrice() != null ? r.getQty().multiply(p.getPackPrice()) : r.getBaseQty().multiply(p.getUnitPrice());
        r.setRetailAmount(amt.setScale(2, RoundingMode.HALF_UP));
    }

    LineVO lineVO(DocItem r, BigDecimal lotQty) {
        return new LineVO(r.getId(), r.getLineNo(), r.getItemCode(), r.getItemName(), r.getSpec(), r.getManufacturer(), r.getUnit(), r.getPackUnit(),
                r.getPackQty(), r.getUnitType(), r.getQty(), r.getBaseQty(), r.getBatchNo(), r.getProduceDate(), r.getExpiryDate(),
                stock.expiryState(r.getExpiryDate()), r.getCostPrice(), r.getBaseCost(), r.getCostAmount(), r.getRetailPrice(), r.getRetailAmount(),
                r.getStockId(), r.getSrcLotId(), r.getReqItemId(), lotQty, r.getRemark(), r.getSrcItemId());
    }

    private Map<Long, String> reqNos(Collection<Long> ids) {
        Map<Long, String> m = new HashMap<>();
        if (ids.isEmpty()) return m;
        reqs.selectByIds(ids).forEach(r -> m.put(r.getId(), r.getReqNo()));
        dreqs.selectByIds(ids).forEach(r -> m.put(r.getId(), r.getReqNo()));   // 科室领用出库的 req_id 指向科室申领单
        return m;
    }

    String deptName(Long id) { return access.deptLabel(id); }

    DocVO toVO(Doc d, String reqNo) {
        Long me = CurrentUser.idOrNull();
        return new DocVO(d.getId(), d.getDocNo(), d.getDocType(), d.getStoreId(), deptName(d.getStoreId()), d.getItemKind(), d.getSupplierId(),
                d.getSupplierName(), d.getTargetDeptId(), deptName(d.getTargetDeptId()), d.getReqId(), reqNo, d.getReasonCode(), d.getItemCount(),
                d.getCostAmount(), d.getRetailAmount(), d.getStatus(), d.getRemark(), d.getMakerId(), d.getMakerName(), d.getCreatedAt(),
                d.getSubmittedAt(), d.getReviewerName(), d.getReviewedAt(), d.getRejectReason(), d.getCancelReason(), d.getReceiverName(),
                d.getReceivedAt(), d.getRefuseReason(), me != null && me.equals(d.getMakerId()), d.getVersion());
    }

    private static DocVO withRetail(DocVO v, BigDecimal retail) {
        return new DocVO(v.id(), v.docNo(), v.docType(), v.storeId(), v.storeName(), v.itemKind(), v.supplierId(), v.supplierName(), v.targetDeptId(),
                v.targetDeptName(), v.reqId(), v.reqNo(), v.reasonCode(), v.itemCount(), v.costAmount(), retail, v.status(), v.remark(), v.makerId(),
                v.makerName(), v.createdAt(), v.submittedAt(), v.reviewerName(), v.reviewedAt(), v.rejectReason(), v.cancelReason(), v.receiverName(),
                v.receivedAt(), v.refuseReason(), v.mine(), v.version());
    }
}
