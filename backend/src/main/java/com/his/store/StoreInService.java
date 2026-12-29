package com.his.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.Price;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.store.StoreEntities.Doc;
import com.his.store.StoreEntities.DocItem;
import com.his.store.StoreEntities.StockLog;
import com.his.store.StoreEntities.Supplier;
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
 * 采购入库：制单（草稿，可反复修改）→ 提交 → 审核（审核人不能是制单人；审核时才入批次库存）。
 * 审核可退回（回到草稿并记录原因），草稿可作废。制单人为最后一次保存草稿的人。
 */
@Service
public class StoreInService {
    static final int MAX_LINES = 200;
    private final StoreMappers.DocMapper docs;
    private final StoreMappers.DocItemMapper docItems;
    private final StoreAccess access;
    private final StoreItems items;
    private final SupplierService suppliers;
    private final StoreStockService stock;
    private final StorePlanService plans;
    private final SeqService seq;

    public StoreInService(StoreMappers.DocMapper docs, StoreMappers.DocItemMapper docItems, StoreAccess access, StoreItems items,
                          SupplierService suppliers, StoreStockService stock, SeqService seq, StorePlanService plans) {
        this.docs = docs; this.docItems = docItems; this.access = access; this.items = items; this.suppliers = suppliers; this.stock = stock; this.seq = seq;
        this.plans = plans;
    }

    public record InLine(String itemCode, String unitType, BigDecimal qty, BigDecimal costPrice, String batchNo,
                         LocalDate produceDate, LocalDate expiryDate, String remark) {}
    /** planId：引用的采购计划（可空，须为已审核、同库房同类物资）。 */
    public record InForm(Long storeId, String itemKind, Long supplierId, String invoiceNo, LocalDate invoiceDate, String remark, List<InLine> lines,
                         Long planId) {}

    public record DocVO(Long id, String docNo, String docType, Long storeId, String storeName, String itemKind, Long supplierId, String supplierName,
                        String invoiceNo, LocalDate invoiceDate, Integer itemCount, BigDecimal costAmount, BigDecimal retailAmount, String status,
                        String remark, Long makerId, String makerName, LocalDateTime createdAt, LocalDateTime updatedAt, LocalDateTime submittedAt,
                        String reviewerName, LocalDateTime reviewedAt, String rejectReason, String cancelReason, boolean mine, Integer version,
                        Long planId, String planNo) {}

    /** expiryState 见 {@link StoreStockService#expiryState}；priceAbove：最小单位进价高于现行零售价；noPrice：没有现行零售价。 */
    public record LineVO(Long id, Integer lineNo, String itemCode, String itemName, String spec, String manufacturer, String unit, String packUnit,
                         BigDecimal packQty, String unitType, BigDecimal qty, BigDecimal baseQty, String batchNo, LocalDate produceDate,
                         LocalDate expiryDate, String expiryState, BigDecimal costPrice, BigDecimal baseCost, BigDecimal costAmount,
                         BigDecimal retailPrice, BigDecimal retailAmount, boolean priceAbove, boolean noPrice, Long stockId, String remark) {}

    public record DocDetail(DocVO doc, List<LineVO> lines) {}

    // ---------------------------------------------------------------- 查询

    public PageResult<DocVO> page(PageQuery q, Long storeId, String status, String keyword, LocalDate from, LocalDate to) {
        access.require(storeId);
        var w = new LambdaQueryWrapper<Doc>().eq(Doc::getStoreId, storeId).eq(Doc::getDocType, Doc.IN)
                .eq(status != null && !status.isBlank(), Doc::getStatus, status)
                .ge(from != null, Doc::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, Doc::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(Doc::getCreatedAt).orderByDesc(Doc::getId);
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            w.and(x -> x.likeRight(Doc::getDocNo, k).or().like(Doc::getSupplierName, k).or().likeRight(Doc::getInvoiceNo, k));
        }
        String name = access.name(storeId);
        var page = docs.selectPage(q.toPage(), w);
        var nos = plans.planNos(page.getRecords().stream().map(Doc::getPlanId).toList());
        return PageResult.of(page, d -> toVO(d, name, d.getPlanId() == null ? null : nos.get(d.getPlanId())));
    }

    /** 当前用户能看到的各库房待审核数（库房 id → 数量）。 */
    public Map<Long, Long> pendingCounts() {
        Map<Long, Long> m = new LinkedHashMap<>();
        for (StoreAccess.StoreVO s : access.mine())
            m.put(s.id(), docs.selectCount(new LambdaQueryWrapper<Doc>().eq(Doc::getStoreId, s.id()).eq(Doc::getDocType, Doc.IN).eq(Doc::getStatus, Doc.SUBMITTED)));
        return m;
    }

    public DocDetail detail(Long id) {
        Doc d = load(id);
        List<DocItem> rows = lines(id);
        // 未审核的单据按现行价预览零售额；已审核的保持审核时的快照
        Map<String, Price> pm = Doc.REVIEWED.equals(d.getStatus()) ? Map.of()
                : items.retailPrices(d.getItemKind(), rows.stream().map(DocItem::getItemCode).distinct().toList());
        List<LineVO> out = new ArrayList<>();
        BigDecimal retail = BigDecimal.ZERO;
        for (DocItem r : rows) {
            if (!Doc.REVIEWED.equals(d.getStatus())) applyRetail(r, pm.get(r.getItemCode()));
            if (r.getRetailAmount() != null) retail = retail.add(r.getRetailAmount());
            out.add(lineVO(r));
        }
        DocVO vo = toVO(d, access.name(d.getStoreId()), plans.planNo(d.getPlanId()));
        if (!Doc.REVIEWED.equals(d.getStatus())) vo = withRetail(vo, retail);
        return new DocDetail(vo, out);
    }

    // ---------------------------------------------------------------- 制单

    @Transactional
    public DocDetail create(InForm f) {
        access.require(f.storeId(), f.itemKind());
        Doc d = new Doc();
        d.setDocNo(seq.next("STO_IN_NO"));
        d.setDocType(Doc.IN);
        d.setStoreId(f.storeId());
        d.setItemKind(f.itemKind());
        d.setStatus(Doc.DRAFT);
        d.setItemCount(0);
        d.setCostAmount(BigDecimal.ZERO);
        d.setRetailAmount(BigDecimal.ZERO);
        fill(d, f);
        docs.insert(d);
        writeLines(d, f);
        return detail(d.getId());
    }

    @Transactional
    public DocDetail update(Long id, InForm f) {
        Doc d = load(id);
        requireStatus(d, Doc.DRAFT);
        if (!d.getStoreId().equals(f.storeId()) || !d.getItemKind().equals(f.itemKind())) throw new BizException("store.storeChangeNotAllowed");
        fill(d, f);
        if (docs.updateById(d) != 1) throw new BizException("error.concurrentUpdate");
        docItems.delete(new LambdaQueryWrapper<DocItem>().eq(DocItem::getDocId, id));
        writeLines(d, f);
        return detail(id);
    }

    private void fill(Doc d, InForm f) {
        Supplier s = suppliers.get(Optional.ofNullable(f.supplierId()).orElseThrow(() -> new BizException("store.supplierRequired")));
        d.setSupplierId(s.getId());
        d.setSupplierName(s.getName());
        d.setInvoiceNo(SupplierService.trim(f.invoiceNo(), 50));
        if (f.invoiceDate() != null && f.invoiceDate().isAfter(LocalDate.now())) throw new BizException("store.invoiceDateFuture");
        d.setInvoiceDate(f.invoiceDate());
        d.setRemark(SupplierService.trim(f.remark(), 200));
        d.setPlanId(f.planId() == null ? null : plans.requireForIn(f.planId(), d.getStoreId(), d.getItemKind()).getId());
        SessionUser u = CurrentUser.get();
        d.setMakerId(u.userId());
        d.setMakerName(u.displayName());
    }

    /** 校验并写明细，再把行数与进价合计写回单据（d 已保存）。 */
    private void writeLines(Doc d, InForm f) {
        List<InLine> lines = f.lines() == null ? List.of() : f.lines().stream().filter(Objects::nonNull).toList();
        if (lines.isEmpty()) throw new BizException("store.linesRequired");
        if (lines.size() > MAX_LINES) throw new BizException("store.tooManyLines", MAX_LINES);
        Map<String, Item> im = items.map(d.getItemKind(), lines.stream().map(InLine::itemCode).filter(Objects::nonNull).distinct().toList());
        Set<String> seen = new HashSet<>();
        BigDecimal cost = BigDecimal.ZERO;
        int no = 0;
        for (InLine l : lines) {
            Item it = im.get(l.itemCode());
            if (it == null) throw new BizException("catalog.codeNotFound", String.valueOf(l.itemCode()));
            DocItem r = buildLine(d, it, l, ++no);
            if (!seen.add(r.getItemCode() + "|" + r.getBatchNo())) throw new BizException("store.duplicateLine", it.name(), r.getBatchNo());
            docItems.insert(r);
            cost = cost.add(r.getCostAmount());
        }
        Doc cur = docs.selectById(d.getId());
        cur.setItemCount(lines.size());
        cur.setCostAmount(cost);
        cur.setRetailAmount(BigDecimal.ZERO);   // 零售额审核时按现行价定，未审核的详情按现行价预览
        if (docs.updateById(cur) != 1) throw new BizException("error.concurrentUpdate");
    }

    private DocItem buildLine(Doc d, Item it, InLine l, int no) {
        if (it.status() != 1) throw new BizException("store.itemDisabled", it.name());
        String unitType = "BASE".equals(l.unitType()) ? "BASE" : "PACK";
        if (l.qty() == null || l.qty().signum() <= 0) throw new BizException("store.qtyPositiveOf", it.name());
        if (l.costPrice() == null || l.costPrice().signum() < 0) throw new BizException("store.costInvalid", it.name());
        if (l.costPrice().scale() > 4 && l.costPrice().stripTrailingZeros().scale() > 4) throw new BizException("store.costPrecision", it.name());
        BigDecimal factor = "PACK".equals(unitType) ? it.packFactor() : BigDecimal.ONE;
        BigDecimal baseQty = l.qty().multiply(factor);
        if (baseQty.stripTrailingZeros().scale() > it.qtyDecimals()) throw new BizException("store.qtyPrecision", it.name(), it.qtyDecimals());
        boolean drug = StoreEntities.DRUG.equals(d.getItemKind());
        String batch = SupplierService.trim(l.batchNo(), 40);
        if (batch == null) {
            if (drug) throw new BizException("store.batchRequired", it.name());
            batch = StoreEntities.NO_BATCH;
        }
        if (drug && l.expiryDate() == null) throw new BizException("store.expiryRequired", it.name());
        LocalDate today = LocalDate.now();
        if (l.expiryDate() != null && !l.expiryDate().isAfter(today)) throw new BizException("store.expired", it.name(), l.expiryDate().toString());
        if (l.produceDate() != null && l.produceDate().isAfter(today)) throw new BizException("store.produceFuture", it.name());
        if (l.produceDate() != null && l.expiryDate() != null && !l.produceDate().isBefore(l.expiryDate()))
            throw new BizException("store.produceAfterExpiry", it.name());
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
        r.setQty(l.qty());
        r.setBaseQty(baseQty);
        r.setBatchNo(batch);
        r.setProduceDate(l.produceDate());
        r.setExpiryDate(l.expiryDate());
        r.setCostPrice(l.costPrice());
        r.setBaseCost(l.costPrice().divide(factor, 6, RoundingMode.HALF_UP));
        r.setCostAmount(l.qty().multiply(l.costPrice()).setScale(2, RoundingMode.HALF_UP));
        r.setRemark(SupplierService.trim(l.remark(), 200));
        return r;
    }

    // ---------------------------------------------------------------- 流转

    @Transactional
    public DocDetail submit(Long id) {
        Doc d = load(id);
        requireStatus(d, Doc.DRAFT);
        suppliers.requireUsable(d.getSupplierId(), d.getItemKind());
        revalidate(d, lines(id));
        d.setStatus(Doc.SUBMITTED);
        d.setSubmittedAt(LocalDateTime.now());
        if (docs.updateById(d) != 1) throw new BizException("error.concurrentUpdate");
        return detail(id);
    }

    /** 制单人撤回待审核的单据。 */
    @Transactional
    public DocDetail withdraw(Long id) {
        Doc d = load(id);
        requireStatus(d, Doc.SUBMITTED);
        if (!Objects.equals(d.getMakerId(), CurrentUser.get().userId())) throw new BizException(HttpStatus.FORBIDDEN, "store.onlyMakerWithdraw");
        d.setStatus(Doc.DRAFT);
        d.setSubmittedAt(null);
        if (docs.updateById(d) != 1) throw new BizException("error.concurrentUpdate");
        return detail(id);
    }

    @Transactional
    public DocDetail reject(Long id, String reason) {
        Doc d = load(id);
        requireStatus(d, Doc.SUBMITTED);
        requireNotMaker(d);
        String r = SupplierService.trim(reason, 200);
        if (r == null) throw new BizException("store.rejectReasonRequired");
        d.setStatus(Doc.DRAFT);
        d.setSubmittedAt(null);
        d.setRejectReason(r);
        if (docs.updateById(d) != 1) throw new BizException("error.concurrentUpdate");
        return detail(id);
    }

    @Transactional
    public DocDetail cancel(Long id, String reason) {
        Doc d = load(id);
        requireStatus(d, Doc.DRAFT);
        String r = SupplierService.trim(reason, 200);
        if (r == null) throw new BizException("store.cancelReasonRequired");
        d.setStatus(Doc.CANCELLED);
        d.setCancelReason(r);
        if (docs.updateById(d) != 1) throw new BizException("error.concurrentUpdate");
        return detail(id);
    }

    /** 审核：先改状态（乐观锁防重复审核），再逐行入批次库存，零售价取审核时的现行价。 */
    @Transactional
    public DocDetail review(Long id) {
        Doc d = load(id);
        requireStatus(d, Doc.SUBMITTED);
        requireNotMaker(d);
        suppliers.requireUsable(d.getSupplierId(), d.getItemKind());
        List<DocItem> rows = lines(id);
        revalidate(d, rows);
        SessionUser u = CurrentUser.get();
        d.setStatus(Doc.REVIEWED);
        d.setReviewerId(u.userId());
        d.setReviewerName(u.displayName());
        d.setReviewedAt(LocalDateTime.now());
        d.setRejectReason(null);
        if (docs.updateById(d) != 1) throw new BizException("error.concurrentUpdate");
        Map<String, Price> pm = items.retailPrices(d.getItemKind(), rows.stream().map(DocItem::getItemCode).distinct().toList());
        BigDecimal retail = BigDecimal.ZERO;
        for (DocItem r : rows) {
            var lot = stock.receive(new StoreStockService.LotKey(d.getStoreId(), d.getItemKind(), r.getItemCode(), r.getBatchNo(), r.getExpiryDate(),
                    r.getProduceDate(), r.getBaseCost(), d.getSupplierId()), r.getBaseQty(), StockLog.IN, "DOC", d.getId(), d.getDocNo(), r.getRemark());
            applyRetail(r, pm.get(r.getItemCode()));
            r.setStockId(lot.getId());
            if (docItems.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
            if (r.getRetailAmount() != null) retail = retail.add(r.getRetailAmount());
        }
        Doc cur = docs.selectById(id);
        cur.setRetailAmount(retail);
        if (docs.updateById(cur) != 1) throw new BizException("error.concurrentUpdate");
        plans.refresh(cur.getPlanId());
        return detail(id);
    }

    /** 提交 / 审核时再查一遍：品种仍启用、未过期（草稿可能放了几天）。 */
    private void revalidate(Doc d, List<DocItem> rows) {
        if (rows.isEmpty()) throw new BizException("store.linesRequired");
        Map<String, Item> im = items.map(d.getItemKind(), rows.stream().map(DocItem::getItemCode).distinct().toList());
        LocalDate today = LocalDate.now();
        for (DocItem r : rows) {
            Item it = im.get(r.getItemCode());
            if (it == null || it.status() != 1) throw new BizException("store.itemDisabled", r.getItemName());
            if (r.getExpiryDate() != null && !r.getExpiryDate().isAfter(today)) throw new BizException("store.expired", r.getItemName(), r.getExpiryDate().toString());
            stock.checkBatchExpiry(d.getStoreId(), d.getItemKind(), r.getItemCode(), r.getItemName(), r.getBatchNo(), r.getExpiryDate());
        }
    }

    // ---------------------------------------------------------------- 工具

    private Doc load(Long id) {
        Doc d = id == null ? null : docs.selectById(id);
        if (d == null || !Doc.IN.equals(d.getDocType())) throw BizException.notFound("storeDoc");
        access.require(d.getStoreId());
        return d;
    }

    private List<DocItem> lines(Long docId) {
        return docItems.selectList(new LambdaQueryWrapper<DocItem>().eq(DocItem::getDocId, docId).orderByAsc(DocItem::getLineNo));
    }

    private static void requireStatus(Doc d, String status) {
        if (!status.equals(d.getStatus())) throw new BizException("store.statusInvalid", d.getDocNo());
    }

    private static void requireNotMaker(Doc d) {
        if (Objects.equals(d.getMakerId(), CurrentUser.get().userId())) throw new BizException(HttpStatus.FORBIDDEN, "store.reviewerIsMaker");
    }

    /** 零售价：按包装录入时用包装价 × 数量，避免最小单位价四舍五入的误差。 */
    private static void applyRetail(DocItem r, Price p) {
        if (p == null || p.getUnitPrice() == null) { r.setRetailPrice(null); r.setRetailAmount(null); return; }
        r.setRetailPrice(p.getUnitPrice());
        BigDecimal amt = "PACK".equals(r.getUnitType()) && p.getPackPrice() != null ? r.getQty().multiply(p.getPackPrice()) : r.getBaseQty().multiply(p.getUnitPrice());
        r.setRetailAmount(amt.setScale(2, RoundingMode.HALF_UP));
    }

    private LineVO lineVO(DocItem r) {
        boolean noPrice = r.getRetailPrice() == null;
        boolean above = !noPrice && r.getBaseCost().compareTo(r.getRetailPrice()) > 0;
        return new LineVO(r.getId(), r.getLineNo(), r.getItemCode(), r.getItemName(), r.getSpec(), r.getManufacturer(), r.getUnit(), r.getPackUnit(),
                r.getPackQty(), r.getUnitType(), r.getQty(), r.getBaseQty(), r.getBatchNo(), r.getProduceDate(), r.getExpiryDate(),
                stock.expiryState(r.getExpiryDate()), r.getCostPrice(), r.getBaseCost(), r.getCostAmount(), r.getRetailPrice(), r.getRetailAmount(),
                above, noPrice, r.getStockId(), r.getRemark());
    }

    private static DocVO toVO(Doc d, String storeName, String planNo) {
        Long me = CurrentUser.idOrNull();
        return new DocVO(d.getId(), d.getDocNo(), d.getDocType(), d.getStoreId(), storeName, d.getItemKind(), d.getSupplierId(), d.getSupplierName(),
                d.getInvoiceNo(), d.getInvoiceDate(), d.getItemCount(), d.getCostAmount(), d.getRetailAmount(), d.getStatus(), d.getRemark(),
                d.getMakerId(), d.getMakerName(), d.getCreatedAt(), d.getUpdatedAt(), d.getSubmittedAt(), d.getReviewerName(), d.getReviewedAt(),
                d.getRejectReason(), d.getCancelReason(), me != null && me.equals(d.getMakerId()), d.getVersion(), d.getPlanId(), planNo);
    }

    private static DocVO withRetail(DocVO v, BigDecimal retail) {
        return new DocVO(v.id(), v.docNo(), v.docType(), v.storeId(), v.storeName(), v.itemKind(), v.supplierId(), v.supplierName(), v.invoiceNo(),
                v.invoiceDate(), v.itemCount(), v.costAmount(), retail, v.status(), v.remark(), v.makerId(), v.makerName(), v.createdAt(), v.updatedAt(),
                v.submittedAt(), v.reviewerName(), v.reviewedAt(), v.rejectReason(), v.cancelReason(), v.mine(), v.version(), v.planId(), v.planNo());
    }
}
