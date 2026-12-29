package com.his.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.pharmacy.LotTraceService;
import com.his.store.StoreEntities.Doc;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/** 库房批号追溯（流水 + 在各药房的去向，供召回）与库存对账。 */
@Service
public class StoreTraceService {
    private final StoreMappers.ReconcileMapper rec;
    private final StoreMappers.DocMapper docs;
    private final StoreMappers.StockMapper stocks;
    private final StoreStockService stock;
    private final StoreAccess access;
    private final StoreItems items;
    private final LotTraceService pharmacyTrace;

    public StoreTraceService(StoreMappers.ReconcileMapper rec, StoreMappers.DocMapper docs, StoreMappers.StockMapper stocks, StoreStockService stock,
                             StoreAccess access, StoreItems items, LotTraceService pharmacyTrace) {
        this.rec = rec; this.docs = docs; this.stocks = stocks; this.stock = stock; this.access = access; this.items = items; this.pharmacyTrace = pharmacyTrace;
    }

    // ---------------------------------------------------------------- 批号追溯

    /** pharmacies：同药品、同批号、同进价的药房批次（药品才有）。 */
    public record TraceVO(StoreStockService.LotVO lot, List<StoreStockService.LogVO> logs, List<LotTraceService.SpreadRow> pharmacies) {}

    public TraceVO trace(Long stockId) {
        StoreStockService.LotVO lot = stock.lot(stockId);
        StoreEntities.Stock s = stocks.selectById(stockId);
        List<LotTraceService.SpreadRow> ph = StoreEntities.DRUG.equals(s.getItemKind())
                ? pharmacyTrace.spread(s.getItemCode(), s.getBatchNo(), s.getCostPrice()) : List.of();
        return new TraceVO(lot, stock.lotLogs(stockId), ph);
    }

    // ---------------------------------------------------------------- 库存对账

    public record Issue(String level, String kind, String itemCode, String itemName, String unit, Long lotId, String batchNo, LocalDate expiryDate,
                        BigDecimal expected, BigDecimal actual) {}

    /** 在途单据：已审核未收货的出库单、待药库接收的退库单。 */
    public record TransitDoc(Long id, String docNo, String docType, String status, String deptName, int itemCount, BigDecimal costAmount, LocalDateTime since) {}

    public record ReconcileVO(Long storeId, String kind, LocalDateTime checkedAt, long itemCount, long lotCount, BigDecimal costAmount,
                              int errorCount, int warnCount, List<Issue> issues, List<TransitDoc> transit, long openDocs) {}

    public ReconcileVO reconcile(Long storeId, String kind) {
        access.require(storeId, kind);
        List<Map<String, Object>> raw = new ArrayList<>();
        List<String> levels = new ArrayList<>(), kinds = new ArrayList<>();
        for (Map<String, Object> m : rec.lotVsLedger(storeId, kind)) { raw.add(m); levels.add("ERROR"); kinds.add("LOT_LEDGER"); }
        for (Map<String, Object> m : rec.expiredLots(storeId, kind)) { raw.add(m); levels.add("WARN"); kinds.add("EXPIRED"); }
        Map<String, StoreItems.Item> im = items.map(kind, raw.stream().map(m -> (String) m.get("code")).distinct().toList());
        List<Issue> issues = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            Map<String, Object> m = raw.get(i);
            StoreItems.Item it = im.get((String) m.get("code"));
            Object exp = m.get("expiry");
            issues.add(new Issue(levels.get(i), kinds.get(i), (String) m.get("code"), it == null ? (String) m.get("code") : it.name(), it == null ? null : it.unit(),
                    ((Number) m.get("lot")).longValue(), (String) m.get("batch"),
                    exp instanceof java.sql.Date d ? d.toLocalDate() : exp instanceof LocalDate d ? d : null, num(m.get("expected")), num(m.get("actual"))));
        }
        List<TransitDoc> transit = new ArrayList<>();
        if (StoreEntities.DRUG.equals(kind)) {
            docs.selectList(new LambdaQueryWrapper<Doc>().eq(Doc::getStoreId, storeId).and(w -> w
                            .and(x -> x.eq(Doc::getDocType, Doc.OUT).eq(Doc::getStatus, Doc.REVIEWED))
                            .or(x -> x.eq(Doc::getDocType, Doc.RET).eq(Doc::getStatus, Doc.SUBMITTED)))
                    .orderByAsc(Doc::getId))
                    .forEach(d -> transit.add(new TransitDoc(d.getId(), d.getDocNo(), d.getDocType(), d.getStatus(), access.deptLabel(d.getTargetDeptId()),
                            d.getItemCount() == null ? 0 : d.getItemCount(), d.getCostAmount(),
                            Doc.OUT.equals(d.getDocType()) ? d.getReviewedAt() : d.getSubmittedAt())));
        }
        long open = docs.selectCount(new LambdaQueryWrapper<Doc>().eq(Doc::getStoreId, storeId).eq(Doc::getItemKind, kind)
                .in(Doc::getDocType, Doc.OUT, Doc.SRET, Doc.LOSS).in(Doc::getStatus, Doc.DRAFT, Doc.SUBMITTED));
        Map<String, Object> s = rec.summary(storeId, kind);
        int errors = (int) issues.stream().filter(i -> "ERROR".equals(i.level())).count();
        return new ReconcileVO(storeId, kind, LocalDateTime.now(), count(s, "items"), count(s, "lots"),
                num(s == null ? null : s.get("cost")).setScale(2, RoundingMode.HALF_UP), errors, issues.size() - errors, issues, transit, open);
    }

    private static BigDecimal num(Object o) { return o == null ? BigDecimal.ZERO : o instanceof BigDecimal b ? b : new BigDecimal(o.toString()); }
    private static long count(Map<String, Object> m, String k) { Object v = m == null ? null : m.get(k); return v == null ? 0 : ((Number) v).longValue(); }
}
