package com.his.store;

import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.store.StoreDocSupport.DocDetail;
import com.his.store.StoreDocSupport.DocForm;
import com.his.store.StoreEntities.Doc;
import com.his.store.StoreEntities.StockLog;
import com.his.store.StoreEntities.Supplier;
import com.his.dict.DictService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * 退供应商（SRET）与报损（LOSS）：按库房批次制单 → 提交 → 审核（审核人不能是制单人，审核时扣批次）。可以选过期批次。
 * 退供应商只能选该供应商供的批次；报损必须选原因（字典 STO_LOSS_REASON）。
 */
@Service
public class StoreWriteoffService {
    static final Set<String> TYPES = Set.of(Doc.SRET, Doc.LOSS);
    private final StoreDocSupport sup;
    private final StoreAccess access;
    private final SupplierService suppliers;
    private final DictService dict;
    private final SeqService seq;

    public StoreWriteoffService(StoreDocSupport sup, StoreAccess access, SupplierService suppliers, DictService dict, SeqService seq) {
        this.sup = sup; this.access = access; this.suppliers = suppliers; this.dict = dict; this.seq = seq;
    }

    public PageResult<StoreDocSupport.DocVO> page(PageQuery q, String docType, Long storeId, String status, String keyword, LocalDate from, LocalDate to) {
        if (docType != null && !TYPES.contains(docType)) throw new BizException("error.validation", "docType");
        access.require(storeId);
        return sup.page(q, docType == null ? TYPES : List.of(docType), storeId, null, status, keyword, from, to, null);
    }

    public DocDetail detail(Long id) {
        Doc d = load(id);
        return sup.detail(d);
    }

    private Doc load(Long id) {
        Doc d = sup.load(id, TYPES);
        access.require(d.getStoreId());
        return d;
    }

    @Transactional
    public DocDetail create(String docType, DocForm f) {
        if (!TYPES.contains(docType)) throw new BizException("error.validation", "docType");
        access.require(f.storeId(), f.itemKind());
        Doc d = sup.newDoc(docType, seq.next(Doc.SRET.equals(docType) ? "STO_SRET_NO" : "STO_LOSS_NO"), f.storeId(), f.itemKind());
        fill(d, f);
        sup.docs.insert(d);
        sup.writeLotLines(d, f.lines(), true, d.getSupplierId());
        return sup.detail(sup.docs.selectById(d.getId()));
    }

    @Transactional
    public DocDetail update(Long id, DocForm f) {
        Doc d = load(id);
        StoreDocSupport.requireStatus(d, Doc.DRAFT);
        if (!d.getStoreId().equals(f.storeId()) || !d.getItemKind().equals(f.itemKind())) throw new BizException("store.storeChangeNotAllowed");
        fill(d, f);
        sup.stampMaker(d);
        sup.save(d);
        sup.replaceLines(d);
        sup.writeLotLines(d, f.lines(), true, d.getSupplierId());
        return sup.detail(sup.docs.selectById(id));
    }

    private void fill(Doc d, DocForm f) {
        if (Doc.SRET.equals(d.getDocType())) {
            if (f.supplierId() == null) throw new BizException("store.supplierRequired");
            Supplier s = suppliers.get(f.supplierId());
            d.setSupplierId(s.getId());
            d.setSupplierName(s.getName());
        } else {
            String reason = f.reasonCode() == null ? null : f.reasonCode().trim();
            if (reason == null || reason.isEmpty()) throw new BizException("store.lossReasonRequired");
            if (!dict.exists("STO_LOSS_REASON", reason)) throw new BizException("error.validation", "reasonCode");
            d.setReasonCode(reason);
        }
        d.setRemark(SupplierService.trim(f.remark(), 200));
        if (Doc.LOSS.equals(d.getDocType()) && "OTHER".equals(d.getReasonCode()) && d.getRemark() == null) throw new BizException("store.lossOtherRemark");
    }

    @Transactional public DocDetail submit(Long id) { Doc d = load(id); sup.submit(d); return sup.detail(sup.docs.selectById(id)); }
    @Transactional public DocDetail withdraw(Long id) { Doc d = load(id); sup.withdraw(d); return sup.detail(sup.docs.selectById(id)); }
    @Transactional public DocDetail reject(Long id, String reason) { Doc d = load(id); sup.reject(d, reason); return sup.detail(sup.docs.selectById(id)); }
    @Transactional public DocDetail cancel(Long id, String reason) { Doc d = load(id); sup.cancel(d, reason); return sup.detail(sup.docs.selectById(id)); }

    @Transactional
    public DocDetail review(Long id) {
        Doc d = load(id);
        sup.markReviewed(d);
        sup.deductLines(d, Doc.SRET.equals(d.getDocType()) ? StockLog.SRET : StockLog.LOSS);
        return sup.detail(sup.docs.selectById(id));
    }
}
