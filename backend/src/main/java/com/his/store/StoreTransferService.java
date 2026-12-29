package com.his.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.Price;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.org.Dept;
import com.his.pharmacy.PharmacyAccess;
import com.his.pharmacy.StockService;
import com.his.security.CurrentUser;
import com.his.store.StoreDocSupport.DocDetail;
import com.his.store.StoreDocSupport.DocForm;
import com.his.store.StoreDocSupport.LotLine;
import com.his.store.StoreEntities.Doc;
import com.his.store.StoreEntities.DocItem;
import com.his.store.StoreEntities.Req;
import com.his.store.StoreEntities.ReqItem;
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
 * 药库 ↔ 药房调拨。
 * 出库（OUT）：药库制单（可由请领单按效期先到先出自动分配批次）→ 提交 → 审核（扣药库批次，计入请领已出库）→ 药房收货（入药房同批次）或拒收（退回药库原批次）。
 * 退库（RET）：药房按药房批次制单 → 提交（扣药房批次）→ 药库接收（入药库批次）或拒收（退回药房原批次）。
 */
@Service
public class StoreTransferService {
    static final Set<String> TYPES = Set.of(Doc.OUT, Doc.RET);
    private final StoreDocSupport sup;
    private final StoreReqService reqService;
    private final StoreMappers.ReqItemMapper reqItems;
    private final StoreStockService stock;
    private final StoreItems items;
    private final StoreAccess access;
    private final PharmacyAccess pharmacies;
    private final StockService pharmacyStock;
    private final SeqService seq;

    public StoreTransferService(StoreDocSupport sup, StoreReqService reqService, StoreMappers.ReqItemMapper reqItems, StoreStockService stock,
                                StoreItems items, StoreAccess access, PharmacyAccess pharmacies, StockService pharmacyStock, SeqService seq) {
        this.sup = sup; this.reqService = reqService; this.reqItems = reqItems; this.stock = stock; this.items = items; this.access = access;
        this.pharmacies = pharmacies; this.pharmacyStock = pharmacyStock; this.seq = seq;
    }

    /** 退库一行：药房批次 + 数量。 */
    public record RetLine(Long lotId, String unitType, BigDecimal qty, String remark) {}
    public record RetForm(Long pharmacyId, Long storeId, String remark, List<RetLine> lines) {}

    // ---------------------------------------------------------------- 查询 / 范围

    /** 库房一侧：出库单 + 药房退来的退库单；药房一侧：发给本药房的出库单（已审核起）+ 本药房的退库单。 */
    public PageResult<StoreDocSupport.DocVO> page(PageQuery q, String docType, Long storeId, Long pharmacyId, String status, String keyword,
                                                 LocalDate from, LocalDate to) {
        if (docType != null && !TYPES.contains(docType)) throw new BizException("error.validation", "docType");
        Collection<String> types = docType == null ? TYPES : List.of(docType);
        if (storeId != null) {
            access.require(storeId);
            // 药房尚未提交的退库单不给药库看
            return sup.page(q, types, storeId, null, status, keyword, from, to,
                    w -> w.and(x -> x.ne(Doc::getDocType, Doc.RET).or().notIn(Doc::getStatus, Doc.DRAFT, Doc.CANCELLED)));
        }
        pharmacies.require(pharmacyId);
        // 药库还没审核的出库单不给药房看
        return sup.page(q, types, null, pharmacyId, status, keyword, from, to,
                w -> w.and(x -> x.ne(Doc::getDocType, Doc.OUT).or().notIn(Doc::getStatus, Doc.DRAFT, Doc.SUBMITTED, Doc.CANCELLED)));
    }

    public DocDetail detail(Long id) {
        Doc d = sup.load(id, TYPES);
        requireView(d);
        return sup.detail(d);
    }

    private void requireView(Doc d) {
        var u = CurrentUser.get();
        boolean storeSide = u.has("store:out") && access.allowed(d.getStoreId());
        boolean pharmSide = u.has("pharmacy:req") && pharmacies.allowed(d.getTargetDeptId());
        if (!storeSide && !pharmSide) throw new BizException(HttpStatus.FORBIDDEN, "store.noAccess");
        // 药房看不到药库还没审核的出库单；药库看不到药房还没提交的退库单
        if (!storeSide && Doc.OUT.equals(d.getDocType()) && List.of(Doc.DRAFT, Doc.SUBMITTED, Doc.CANCELLED).contains(d.getStatus()))
            throw new BizException(HttpStatus.FORBIDDEN, "store.noAccess");
        if (!pharmSide && Doc.RET.equals(d.getDocType()) && List.of(Doc.DRAFT, Doc.CANCELLED).contains(d.getStatus()))
            throw new BizException(HttpStatus.FORBIDDEN, "store.noAccess");
    }

    // ---------------------------------------------------------------- 出库：制单

    /** 库房一侧选收货药房：只校验是启用的药房（库房人员的数据范围不含药房）。 */
    private Dept requirePharmacy(Long id) {
        if (id == null) throw new BizException("store.targetRequired");
        Dept d = sup.depts.get(id);
        if (!PharmacyAccess.UNIT_TYPE.equals(d.getUnitType()) || !Integer.valueOf(1).equals(d.getStatus()))
            throw new BizException("pharmacy.notPharmacy", d.getName());
        return d;
    }

    @Transactional
    public DocDetail createOut(DocForm f) {
        access.require(f.storeId(), StoreEntities.DRUG);
        Doc d = sup.newDoc(Doc.OUT, seq.next("STO_OUT_NO"), f.storeId(), StoreEntities.DRUG);
        if (f.lines() != null && f.lines().stream().anyMatch(l -> l != null && l.reqItemId() != null)) throw new BizException("store.reqLineWithoutReq");
        d.setTargetDeptId(requirePharmacy(f.targetDeptId()).getId());
        d.setRemark(SupplierService.trim(f.remark(), 200));
        sup.docs.insert(d);
        sup.writeLotLines(d, f.lines(), false, null);
        return sup.detail(sup.docs.selectById(d.getId()));
    }

    /** 按请领单生成出库草稿：每个品种取剩余数量，按效期先到先出分配到可用批次（库存不够时能出多少出多少）。 */
    @Transactional
    public DocDetail issueFromReq(Long reqId) {
        Req r = reqService.requireIssuable(reqId);
        access.require(r.getStoreId(), StoreEntities.DRUG);
        Map<Long, BigDecimal> pending = reqService.pendingByItem(reqId, null);
        Map<Long, BigDecimal> held = new HashMap<>();
        List<LotLine> lines = new ArrayList<>();
        Map<String, Item> im = items.map(StoreEntities.DRUG, reqService.lines(reqId).stream().map(ReqItem::getDrugCode).distinct().toList());
        for (ReqItem ri : reqService.lines(reqId)) {
            BigDecimal need = ri.getBaseQty().subtract(ri.getIssuedQty()).subtract(pending.getOrDefault(ri.getId(), BigDecimal.ZERO));
            Item it = im.get(ri.getDrugCode());
            if (need.signum() <= 0 || it == null) continue;
            List<Stock> fefo = stock.fefo(r.getStoreId(), StoreEntities.DRUG, ri.getDrugCode());
            held.putAll(sup.pendingByLot(fefo.stream().map(Stock::getId).toList(), null));
            for (Stock lot : fefo) {
                if (need.signum() <= 0) break;
                BigDecimal free = lot.getQty().subtract(held.getOrDefault(lot.getId(), BigDecimal.ZERO));   // 扣掉其他未审核单据占用的
                if (free.signum() <= 0) continue;
                BigDecimal take = free.min(need);
                BigDecimal f = it.packFactor();
                boolean pack = f.compareTo(BigDecimal.ONE) > 0 && take.remainder(f).signum() == 0;
                lines.add(new LotLine(lot.getId(), pack ? "PACK" : "BASE", pack ? take.divide(f, 0, RoundingMode.UNNECESSARY) : take, ri.getId(), null));
                need = need.subtract(take);
            }
        }
        if (lines.isEmpty()) throw new BizException("store.nothingToIssue", r.getReqNo());
        Doc d = sup.newDoc(Doc.OUT, seq.next("STO_OUT_NO"), r.getStoreId(), StoreEntities.DRUG);
        d.setTargetDeptId(r.getPharmacyId());
        d.setReqId(r.getId());
        sup.docs.insert(d);
        sup.writeLotLines(d, lines, false, null);
        checkAgainstReq(d);
        return sup.detail(sup.docs.selectById(d.getId()));
    }

    @Transactional
    public DocDetail updateOut(Long id, DocForm f) {
        Doc d = sup.load(id, Set.of(Doc.OUT));
        access.require(d.getStoreId());
        StoreDocSupport.requireStatus(d, Doc.DRAFT);
        if (!d.getStoreId().equals(f.storeId())) throw new BizException("store.storeChangeNotAllowed");
        if (d.getReqId() == null) d.setTargetDeptId(requirePharmacy(f.targetDeptId()).getId());
        else if (f.lines() != null && f.lines().stream().anyMatch(l -> l != null && l.reqItemId() == null)) throw new BizException("store.reqLineRequired");
        d.setRemark(SupplierService.trim(f.remark(), 200));
        sup.stampMaker(d);
        sup.save(d);
        sup.replaceLines(d);
        sup.writeLotLines(d, f.lines(), false, null);
        checkAgainstReq(d);
        return sup.detail(sup.docs.selectById(id));
    }

    /** 关联请领单时：明细必须是该请领单的品种，且 本单 + 已出库 + 其他未审核出库单 ≤ 请领数量。 */
    private void checkAgainstReq(Doc d) {
        if (d.getReqId() == null) return;
        Map<Long, ReqItem> rm = new HashMap<>();
        reqService.lines(d.getReqId()).forEach(i -> rm.put(i.getId(), i));
        Map<Long, BigDecimal> mine = new HashMap<>();
        for (DocItem i : sup.lines(d.getId())) {
            ReqItem ri = rm.get(i.getReqItemId());
            if (ri == null || !ri.getDrugCode().equals(i.getItemCode())) throw new BizException("store.notInReq", i.getItemName());
            mine.merge(ri.getId(), i.getBaseQty(), BigDecimal::add);
        }
        Map<Long, BigDecimal> others = reqService.pendingByItem(d.getReqId(), d.getId());
        for (var e : mine.entrySet()) {
            ReqItem ri = rm.get(e.getKey());
            BigDecimal total = e.getValue().add(ri.getIssuedQty()).add(others.getOrDefault(ri.getId(), BigDecimal.ZERO));
            if (total.compareTo(ri.getBaseQty()) > 0)
                throw new BizException("store.overIssue", ri.getDrugName(), StoreStockService.fmt(ri.getBaseQty()), ri.getUnit() == null ? "" : ri.getUnit());
        }
    }

    // ---------------------------------------------------------------- 出库：流转

    @Transactional
    public DocDetail submitOut(Long id) {
        Doc d = outForStore(id);
        if (d.getReqId() != null) reqService.requireIssuable(d.getReqId());
        checkAgainstReq(d);
        sup.submit(d);
        return sup.detail(sup.docs.selectById(id));
    }

    @Transactional public DocDetail withdrawOut(Long id) { Doc d = outForStore(id); sup.withdraw(d); return sup.detail(sup.docs.selectById(id)); }
    @Transactional public DocDetail rejectOut(Long id, String reason) { Doc d = outForStore(id); sup.reject(d, reason); return sup.detail(sup.docs.selectById(id)); }
    @Transactional public DocDetail cancelOut(Long id, String reason) { Doc d = outForStore(id); sup.cancel(d, reason); return sup.detail(sup.docs.selectById(id)); }

    /** 审核：扣药库批次，计入请领已出库，单据进入待药房收货。 */
    @Transactional
    public DocDetail reviewOut(Long id) {
        Doc d = outForStore(id);
        if (d.getReqId() != null) { reqService.requireIssuable(d.getReqId()); checkAgainstReq(d); }
        sup.markReviewed(d);
        sup.deductLines(d, StockLog.OUT);
        reqService.issued(d.getReqId(), byReqItem(d.getId(), BigDecimal.ONE));
        return sup.detail(sup.docs.selectById(id));
    }

    private Doc outForStore(Long id) {
        Doc d = sup.load(id, Set.of(Doc.OUT));
        access.require(d.getStoreId());
        return d;
    }

    private Map<Long, BigDecimal> byReqItem(Long docId, BigDecimal sign) {
        Map<Long, BigDecimal> m = new HashMap<>();
        for (DocItem i : sup.lines(docId)) if (i.getReqItemId() != null) m.merge(i.getReqItemId(), i.getBaseQty().multiply(sign), BigDecimal::add);
        return m;
    }

    // ---------------------------------------------------------------- 出库：药房收货 / 拒收

    @Transactional
    public DocDetail receiveOut(Long id) {
        Doc d = sup.load(id, Set.of(Doc.OUT));
        pharmacies.require(d.getTargetDeptId());
        StoreDocSupport.requireStatus(d, Doc.REVIEWED);
        stampReceiver(d, Doc.RECEIVED, null);
        for (DocItem i : sup.lines(id)) {
            Stock lot = sup.stocks.selectById(i.getStockId());
            pharmacyStock.receiveFromStore(d.getTargetDeptId(), i.getItemCode(), i.getBaseQty(),
                    new StockService.LotSpec(i.getBatchNo(), i.getExpiryDate(), i.getProduceDate(), i.getBaseCost(), lot == null ? null : lot.getSupplierId()),
                    d.getId(), d.getDocNo(), i.getRemark());
        }
        return sup.detail(sup.docs.selectById(id));
    }

    /** 拒收：货退回药库原批次，请领单扣回已出库数量。 */
    @Transactional
    public DocDetail refuseOut(Long id, String reason) {
        Doc d = sup.load(id, Set.of(Doc.OUT));
        pharmacies.require(d.getTargetDeptId());
        StoreDocSupport.requireStatus(d, Doc.REVIEWED);
        stampReceiver(d, Doc.REFUSED, requireReason(reason));
        for (DocItem i : sup.lines(id)) {
            Stock lot = sup.stocks.selectById(i.getStockId());
            if (lot == null) throw BizException.notFound("stockLot");
            stock.change(lot, i.getBaseQty(), StockLog.OUT_BACK, "DOC", d.getId(), d.getDocNo(), reason);
        }
        reqService.issued(d.getReqId(), byReqItem(id, BigDecimal.ONE.negate()));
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

    // ---------------------------------------------------------------- 退库（药房 → 药库）

    @Transactional
    public DocDetail createRet(RetForm f) {
        pharmacies.require(f.pharmacyId());
        access.requireDrugStore(f.storeId());
        Doc d = sup.newDoc(Doc.RET, seq.next("STO_RET_NO"), f.storeId(), StoreEntities.DRUG);
        d.setTargetDeptId(f.pharmacyId());
        d.setRemark(SupplierService.trim(f.remark(), 200));
        sup.docs.insert(d);
        writeRetLines(d, f.lines());
        return sup.detail(sup.docs.selectById(d.getId()));
    }

    @Transactional
    public DocDetail updateRet(Long id, RetForm f) {
        Doc d = retForPharmacy(id);
        StoreDocSupport.requireStatus(d, Doc.DRAFT);
        if (!d.getTargetDeptId().equals(f.pharmacyId())) throw new BizException("store.storeChangeNotAllowed");
        access.requireDrugStore(f.storeId());
        d.setStoreId(f.storeId());
        d.setRemark(SupplierService.trim(f.remark(), 200));
        sup.stampMaker(d);
        sup.save(d);
        sup.replaceLines(d);
        writeRetLines(d, f.lines());
        return sup.detail(sup.docs.selectById(id));
    }

    private void writeRetLines(Doc d, List<RetLine> input) {
        List<RetLine> lines = input == null ? List.of() : input.stream().filter(Objects::nonNull).toList();
        if (lines.isEmpty()) throw new BizException("store.linesRequired");
        if (lines.size() > StoreDocSupport.MAX_LINES) throw new BizException("store.tooManyLines", StoreDocSupport.MAX_LINES);
        Set<Long> seen = new HashSet<>();
        BigDecimal cost = BigDecimal.ZERO;
        int no = 0;
        for (RetLine l : lines) {
            if (l.lotId() == null) throw BizException.notFound("stockLot");
            StockService.LotVO lot = pharmacyStock.lot(l.lotId());
            if (!Objects.equals(pharmacyStock.lotPharmacy(l.lotId()), d.getTargetDeptId())) throw BizException.notFound("stockLot");
            Item it = items.require(StoreEntities.DRUG, lot.drugCode());
            if ("INIT".equals(lot.source())) throw new BizException("store.initLotNoReturn", it.name());   // 期初批次无批号、无进价
            if (!seen.add(l.lotId())) throw new BizException("store.duplicateLine", it.name(), lot.batchNo());
            String unitType = "PACK".equals(l.unitType()) ? "PACK" : "BASE";
            if (l.qty() == null || l.qty().signum() <= 0) throw new BizException("store.qtyPositiveOf", it.name());
            BigDecimal factor = "PACK".equals(unitType) ? it.packFactor() : BigDecimal.ONE;
            BigDecimal base = l.qty().multiply(factor);
            if (base.stripTrailingZeros().scale() > it.qtyDecimals()) throw new BizException("store.qtyPrecision", it.name(), it.qtyDecimals());
            if (base.compareTo(lot.qty()) > 0) throw new BizException("store.stockNotEnough", it.name(), lot.batchNo(), StoreStockService.fmt(lot.qty()), it.unit());
            DocItem r = new DocItem();
            r.setDocId(d.getId());
            r.setLineNo(++no);
            r.setItemKind(StoreEntities.DRUG);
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
            r.setBatchNo(lot.batchNo());
            r.setProduceDate(lot.produceDate());
            r.setExpiryDate(lot.expiryDate());
            r.setBaseCost(lot.costPrice());
            r.setCostPrice(lot.costPrice().multiply(factor).setScale(4, RoundingMode.HALF_UP));
            r.setCostAmount(base.multiply(lot.costPrice()).setScale(2, RoundingMode.HALF_UP));
            r.setSrcLotId(l.lotId());
            r.setRemark(SupplierService.trim(l.remark(), 200));
            sup.docItems.insert(r);
            cost = cost.add(r.getCostAmount());
        }
        sup.saveTotals(d.getId(), lines.size(), cost);
    }

    /** 药房提交退库：从药房批次扣出（在途），等药库接收。 */
    @Transactional
    public DocDetail submitRet(Long id) {
        Doc d = retForPharmacy(id);
        StoreDocSupport.requireStatus(d, Doc.DRAFT);
        access.requireDrugStore(d.getStoreId());
        sup.submit(d);
        for (DocItem i : sup.lines(id)) pharmacyStock.returnToStore(i.getSrcLotId(), i.getBaseQty(), d.getId(), d.getDocNo(), i.getRemark());
        return sup.detail(sup.docs.selectById(id));
    }

    @Transactional
    public DocDetail cancelRet(Long id, String reason) {
        Doc d = retForPharmacy(id);
        sup.cancel(d, reason);
        return sup.detail(sup.docs.selectById(id));
    }

    /** 药库接收退库：入药库同批号同进价的批次（原出库批次）。 */
    @Transactional
    public DocDetail receiveRet(Long id) {
        Doc d = sup.load(id, Set.of(Doc.RET));
        access.require(d.getStoreId(), StoreEntities.DRUG);
        StoreDocSupport.requireStatus(d, Doc.SUBMITTED);
        stampReceiver(d, Doc.RECEIVED, null);
        List<DocItem> rows = sup.lines(id);
        Map<String, Price> pm = items.retailPrices(StoreEntities.DRUG, rows.stream().map(DocItem::getItemCode).distinct().toList());
        BigDecimal retail = BigDecimal.ZERO;
        for (DocItem i : rows) {
            Stock lot = stock.receive(new StoreStockService.LotKey(d.getStoreId(), StoreEntities.DRUG, i.getItemCode(), i.getBatchNo(), i.getExpiryDate(),
                    i.getProduceDate(), i.getBaseCost(), null), i.getBaseQty(), StockLog.RET, "DOC", d.getId(), d.getDocNo(), i.getRemark());
            i.setStockId(lot.getId());
            StoreDocSupport.applyRetail(i, pm.get(i.getItemCode()));
            if (sup.docItems.updateById(i) != 1) throw new BizException("error.concurrentUpdate");
            if (i.getRetailAmount() != null) retail = retail.add(i.getRetailAmount());
        }
        Doc cur = sup.docs.selectById(id);
        cur.setRetailAmount(retail);
        sup.save(cur);
        return sup.detail(sup.docs.selectById(id));
    }

    /** 药库拒收退库：货退回药房原批次。 */
    @Transactional
    public DocDetail refuseRet(Long id, String reason) {
        Doc d = sup.load(id, Set.of(Doc.RET));
        access.require(d.getStoreId(), StoreEntities.DRUG);
        StoreDocSupport.requireStatus(d, Doc.SUBMITTED);
        stampReceiver(d, Doc.REFUSED, requireReason(reason));
        for (DocItem i : sup.lines(id))
            pharmacyStock.returnRefused(d.getTargetDeptId(), i.getItemCode(), i.getBaseQty(),
                    new StockService.LotSpec(i.getBatchNo(), i.getExpiryDate(), i.getProduceDate(), i.getBaseCost(), null), d.getId(), d.getDocNo(), reason);
        return sup.detail(sup.docs.selectById(id));
    }

    private Doc retForPharmacy(Long id) {
        Doc d = sup.load(id, Set.of(Doc.RET));
        pharmacies.require(d.getTargetDeptId());
        return d;
    }

    /** 当前用户各库房的待办：待审核出库、待接收退库；药房一侧：待收货出库。 */
    public Map<String, Long> storeTodo(Long storeId) {
        access.require(storeId);
        Map<String, Long> m = new LinkedHashMap<>();
        m.put("reqPending", reqService.countForStore(storeId));
        m.put("outSubmitted", sup.docs.selectCount(new LambdaQueryWrapper<Doc>().eq(Doc::getStoreId, storeId).eq(Doc::getDocType, Doc.OUT).eq(Doc::getStatus, Doc.SUBMITTED)));
        m.put("retSubmitted", sup.docs.selectCount(new LambdaQueryWrapper<Doc>().eq(Doc::getStoreId, storeId).eq(Doc::getDocType, Doc.RET).eq(Doc::getStatus, Doc.SUBMITTED)));
        return m;
    }

    public Map<String, Long> pharmacyTodo(Long pharmacyId) {
        pharmacies.require(pharmacyId);
        Map<String, Long> m = new LinkedHashMap<>();
        m.put("outToReceive", sup.docs.selectCount(new LambdaQueryWrapper<Doc>().eq(Doc::getTargetDeptId, pharmacyId).eq(Doc::getDocType, Doc.OUT).eq(Doc::getStatus, Doc.REVIEWED)));
        return m;
    }
}
