package com.his.pharmacy;

import com.his.common.exception.BizException;
import com.his.common.report.StockLedger;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.CatalogServices;
import com.his.catalog.Drug;
import com.his.patient.Patient;
import com.his.patient.PatientService;
import com.his.pharmacy.IpPharmacyEntities.IpReqItem;
import com.his.pharmacy.PharmacyEntities.RxTask;
import com.his.pharmacy.PharmacyEntities.RxTaskItem;
import com.his.pharmacy.PharmacyEntities.StockLog;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 药房批号追溯（某批次发给了哪些患者）与库存对账（总数、批次、流水三者一致）。 */
@Service
public class LotTraceService {
    private final PharmacyMappers.StockLogMapper logs;
    private final PharmacyMappers.ReconcileMapper rec;
    private final PharmacyMappers.RxTaskItemMapper taskItems;
    private final PharmacyMappers.RxTaskMapper tasks;
    private final IpPharmacyEntities.IpReqItemMapper ipItems;
    private final StockService stock;
    private final PatientService patients;
    private final CatalogServices.DrugService drugs;
    private final PharmacyAccess access;

    public LotTraceService(PharmacyMappers.StockLogMapper logs, PharmacyMappers.ReconcileMapper rec, PharmacyMappers.RxTaskItemMapper taskItems,
                           PharmacyMappers.RxTaskMapper tasks, IpPharmacyEntities.IpReqItemMapper ipItems, StockService stock, PatientService patients,
                           CatalogServices.DrugService drugs, PharmacyAccess access) {
        this.logs = logs; this.rec = rec; this.taskItems = taskItems; this.tasks = tasks; this.ipItems = ipItems; this.stock = stock;
        this.patients = patients; this.drugs = drugs; this.access = access;
    }

    // ---------------------------------------------------------------- 批号追溯

    /** lotQty：该行之后的批次结存；patient*：发药 / 退药对应的患者。 */
    public record TraceRow(Long id, LocalDateTime time, String changeType, BigDecimal qtyChange, BigDecimal lotQty, String refType, String refNo,
                           Long patientId, String patientNo, String patientName, String remark, String operatorName) {}

    public record TraceVO(StockService.LotVO lot, List<TraceRow> rows, BigDecimal dispensed, BigDecimal returned, int patientCount) {}

    private static final Set<String> OP = Set.of(StockLog.DISPENSE, StockLog.RETURN);
    private static final Set<String> IP = Set.of(IpDispenseService.STOCK_DISPENSE, IpDispenseService.STOCK_RETURN);

    public TraceVO trace(Long lotId) {
        StockService.LotVO lot = stock.lot(lotId);   // 含药房权限校验
        List<StockLog> list = logs.selectList(new LambdaQueryWrapper<StockLog>().eq(StockLog::getLotId, lotId).orderByAsc(StockLog::getId));
        // 发药明细 → 患者
        Set<Long> opItems = list.stream().filter(l -> OP.contains(l.getChangeType()) && l.getItemId() != null).map(StockLog::getItemId).collect(Collectors.toSet());
        Set<Long> ipItemIds = list.stream().filter(l -> IP.contains(l.getChangeType()) && l.getItemId() != null).map(StockLog::getItemId).collect(Collectors.toSet());
        Map<Long, Long> itemPatient = new HashMap<>();
        if (!opItems.isEmpty()) {
            List<RxTaskItem> its = taskItems.selectByIds(opItems);
            Map<Long, RxTask> tm = its.isEmpty() ? Map.of() : tasks.selectByIds(its.stream().map(RxTaskItem::getTaskId).collect(Collectors.toSet()))
                    .stream().collect(Collectors.toMap(RxTask::getId, Function.identity()));
            its.forEach(i -> { RxTask t = tm.get(i.getTaskId()); if (t != null) itemPatient.put(i.getId(), t.getPatientId()); });
        }
        if (!ipItemIds.isEmpty()) ipItems.selectByIds(ipItemIds).forEach(i -> itemPatient.put(i.getId(), i.getPatientId()));
        Map<Long, Patient> pm = itemPatient.isEmpty() ? Map.of() : patients.mapByIds(new HashSet<>(itemPatient.values()));
        BigDecimal running = BigDecimal.ZERO, dispensed = BigDecimal.ZERO, returned = BigDecimal.ZERO;
        Set<Long> pids = new HashSet<>();
        List<TraceRow> rows = new ArrayList<>();
        for (StockLog l : list) {
            running = running.add(l.getQtyChange());
            Long pid = l.getItemId() == null ? null : itemPatient.get(l.getItemId());
            Patient p = pid == null ? null : pm.get(pid);
            if (OP.contains(l.getChangeType()) || IP.contains(l.getChangeType())) {
                if (l.getQtyChange().signum() < 0) { dispensed = dispensed.add(l.getQtyChange().negate()); if (pid != null) pids.add(pid); }
                else returned = returned.add(l.getQtyChange());
            }
            rows.add(new TraceRow(l.getId(), l.getCreatedAt(), l.getChangeType(), l.getQtyChange(), running, l.getRefType(), l.getRefNo(),
                    pid, p == null ? null : p.getPatientNo(), p == null ? null : p.getName(), l.getRemark(), l.getOperatorName()));
        }
        Collections.reverse(rows);   // 新的在前
        return new TraceVO(lot, rows, dispensed, returned, pids.size());
    }

    /** 药库批次在药房的去向（不含患者信息，供药库追溯 / 召回）：received 调入、back 退回药库、dispensed 发药、returned 退药、times 发药人次。 */
    public record SpreadRow(Long pharmacyId, String pharmacyName, String pharmacyNameEn, Long lotId, BigDecimal qty, BigDecimal received, BigDecimal back,
                            BigDecimal dispensed, BigDecimal returned, long times) {}

    public List<SpreadRow> spread(String drugCode, String batchNo, BigDecimal costPrice) {
        return rec.spread(drugCode, batchNo, costPrice).stream().map(m -> {
            Long ph = ((Number) m.get("pharmacy")).longValue();
            return new SpreadRow(ph, access.name(ph), access.nameEn(ph), ((Number) m.get("lot")).longValue(), StockService.num(m.get("qty")), StockService.num(m.get("received")),
                    StockService.num(m.get("back")), StockService.num(m.get("dispensed")), StockService.num(m.get("returned")),
                    ((Number) m.get("times")).longValue());
        }).toList();
    }

    // ---------------------------------------------------------------- 库存对账

    /** level：ERROR 账实不符（应为 0 条）/ WARN 需处理（如过期批次仍有库存）。 */
    public record Issue(String level, String kind, String drugCode, String drugName, String unit, Long lotId, String batchNo, LocalDate expiryDate,
                        BigDecimal expected, BigDecimal actual) {}

    public record ReconcileVO(Long pharmacyId, LocalDateTime checkedAt, long drugCount, long lotCount, long initLotCount, BigDecimal costAmount,
                              int errorCount, int warnCount, List<Issue> issues) {}

    public ReconcileVO reconcile(Long pharmacyId) {
        access.require(pharmacyId);
        List<Issue> out = new ArrayList<>();
        add(out, "ERROR", "TOTAL_LOTS", rec.totalVsLots(pharmacyId));
        add(out, "ERROR", "TOTAL_LEDGER", rec.totalVsLedger(pharmacyId));
        add(out, "ERROR", "LOT_LEDGER", rec.lotVsLedger(pharmacyId));
        add(out, "WARN", "EXPIRED", rec.expiredLots(pharmacyId));
        Map<String, Drug> dm = drugs.mapByCodes(out.stream().map(Issue::drugCode).distinct().toList());
        List<Issue> named = out.stream().map(i -> {
            Drug d = dm.get(i.drugCode());
            return new Issue(i.level(), i.kind(), i.drugCode(), d == null ? i.drugCode() : d.getName(), d == null ? null : d.getUnit(), i.lotId(),
                    i.batchNo(), i.expiryDate(), i.expected(), i.actual());
        }).toList();
        Map<String, Object> s = rec.summary(pharmacyId);
        int errors = (int) named.stream().filter(i -> "ERROR".equals(i.level())).count();
        return new ReconcileVO(pharmacyId, LocalDateTime.now(), count(s, "drugs"), count(s, "lots"), count(s, "init_lots"),
                StockService.num(s == null ? null : s.get("cost")).setScale(2, java.math.RoundingMode.HALF_UP), errors, named.size() - errors, named);
    }

    private static void add(List<Issue> out, String level, String kind, List<Map<String, Object>> rows) {
        for (Map<String, Object> m : rows) {
            Object lot = m.get("lot"), exp = m.get("expiry");
            LocalDate expiry = exp instanceof java.sql.Date d ? d.toLocalDate() : exp instanceof LocalDate d ? d : null;
            out.add(new Issue(level, kind, (String) m.get("code"), null, null, lot == null ? null : ((Number) lot).longValue(), (String) m.get("batch"),
                    expiry, StockService.num(m.get("expected")), StockService.num(m.get("actual"))));
        }
    }

    private static long count(Map<String, Object> m, String k) {
        Object v = m == null ? null : m.get(k);
        return v == null ? 0 : ((Number) v).longValue();
    }

    // ---------------------------------------------------------------- 预警与进销存

    /** 药房库存预警：expired 已过期仍有库存的批次、near 近效期批次（参数 sto.nearExpiryDays）、low 可用数低于下限的药品。 */
    public record AlertVO(Long pharmacyId, List<StockService.LotVO> expired, List<StockService.LotVO> near, List<StockService.StockVO> low) {}

    public AlertVO alerts(Long pharmacyId) {
        List<StockService.LotVO> lots = stock.lots(pharmacyId, null, null);   // 含药房权限校验
        Comparator<StockService.LotVO> byExpiry = Comparator.comparing(StockService.LotVO::expiryDate);
        return new AlertVO(pharmacyId,
                lots.stream().filter(l -> "EXPIRED".equals(l.expiryState())).sorted(byExpiry).toList(),
                lots.stream().filter(l -> "NEAR".equals(l.expiryState())).sorted(byExpiry).toList(),
                stock.lowStocks(pharmacyId));
    }

    /** 药房进销存分类：药库调入 / 退回药库（含被拒收退回）/ 门诊发药（含退药）/ 住院发药（含退药）/ 盘点损益 / 期初与其他入库。 */
    static final List<StockLedger.Category> LEDGER = List.of(
            new StockLedger.Category("STORE_IN", "IN", Set.of(StockLog.STORE_IN)),
            new StockLedger.Category("OTHER_IN", "IN", Set.of(StockLog.INIT, StockLog.IN, StockLog.IMPORT)),
            new StockLedger.Category("DISPENSE", "OUT", Set.of(StockLog.DISPENSE, StockLog.RETURN, StockLog.EMG_DISPENSE)),
            new StockLedger.Category("IP_DISPENSE", "OUT", Set.of(IpDispenseService.STOCK_DISPENSE, IpDispenseService.STOCK_RETURN)),
            new StockLedger.Category("STORE_RET", "OUT", Set.of(StockLog.STORE_RET, StockLog.RET_BACK)),
            new StockLedger.Category("CHECK", "BOTH", Set.of(StockLog.CHECK)));

    public StockLedger.Report ledger(Long pharmacyId, LocalDate from, LocalDate to) {
        access.require(pharmacyId);
        if (from == null || to == null || to.isBefore(from)) throw new BizException("store.invalidPeriod");
        if (to.isAfter(from.plusDays(366))) throw new BizException("store.periodTooLong", 366);
        LocalDateTime f = from.atStartOfDay(), t = to.plusDays(1).atStartOfDay();
        List<StockLedger.Raw> open = rec.ledgerOpen(pharmacyId, f).stream()
                .map(m -> new StockLedger.Raw((String) m.get("code"), null, StockService.num(m.get("qty")), StockService.num(m.get("cost")))).toList();
        List<StockLedger.Raw> period = rec.ledgerPeriod(pharmacyId, f, t).stream()
                .map(m -> new StockLedger.Raw((String) m.get("code"), (String) m.get("type"), StockService.num(m.get("qty")), StockService.num(m.get("cost")))).toList();
        return StockLedger.build(pharmacyId, deptLabel(pharmacyId), "DRUG", from, to, LEDGER, open, period, codes -> {
            Map<String, StockLedger.Item> m = new HashMap<>();
            drugs.mapByCodes(codes).forEach((k, d) -> m.put(k, new StockLedger.Item(d.getName(), d.getNameEn(), d.getSpec(), d.getUnit())));
            return m;
        });
    }

    private String deptLabel(Long pharmacyId) {
        boolean en = "en".equals(org.springframework.context.i18n.LocaleContextHolder.getLocale().getLanguage());
        String n = en ? access.nameEn(pharmacyId) : null;
        return n != null && !n.isBlank() ? n : access.name(pharmacyId);
    }
}
