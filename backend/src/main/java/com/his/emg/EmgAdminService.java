package com.his.emg;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.Price;
import com.his.catalog.PriceService;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import com.his.common.util.Masking;
import com.his.emg.EmgEntities.*;
import com.his.emg.EmgPayload.ManifestRow;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.patient.Patient;
import com.his.patient.PatientDtos.DuplicateCandidate;
import com.his.patient.PatientDtos.DuplicateCheck;
import com.his.patient.PatientDtos.PatientForm;
import com.his.patient.PatientDtos.PatientVO;
import com.his.patient.PatientService;
import com.his.pharmacy.PharmacyEntities.StockLog;
import com.his.pharmacy.StockService;
import com.his.security.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 主系统侧回传处理（EMG-03）与应急对账（EMG-04）。
 * 回传的收费单先列出差异：患者是否重复（按证件号、手机号、姓名 + 性别 + 出生日期）、药房库存是否够扣、价格是否与当时主系统价格不同；
 * 患者逐个确认（关联已有 / 新建）、库存冲突处理后，整批入账：新建患者、按批次先进先出补扣药房库存、计入收入报表。
 */
@Service
public class EmgAdminService {
    public record BatchRow(Long id, String serverCode, String batchNo, int billCount, BigDecimal paidAmount, BigDecimal refundAmount, String status,
                           LocalDateTime sentAt, String uploaderName, LocalDateTime receivedAt, LocalDateTime postedAt, String postedByName, String message,
                           int pendingCount) {}
    public record Candidate(Long patientId, String patientNo, String name, String genderCode, LocalDate birthDate, String idNoMasked, String phoneMasked,
                            String reason) {}
    public record PatientCheck(Long id, String name, String genderCode, LocalDate birthDate, String idNoMasked, String phoneMasked, Long mainPatientId,
                               String mainPatientNo, String state, String resolveAction, Long resolvedPatientId, String resolvedPatientNo,
                               List<Candidate> candidates, int billCount, boolean locked) {}
    public record StockShort(Long pharmacyId, String pharmacyName, String pharmacyNameEn, String drugCode, String drugName, BigDecimal need,
                             BigDecimal available) {}
    public record PriceDiff(String billNo, String kind, String itemCode, String itemName, BigDecimal emgPrice, BigDecimal mainPrice) {}
    public record ItemRow(String kind, String code, String name, String nameEn, String spec, String unit, BigDecimal price, BigDecimal qty, BigDecimal amount,
                          Long pharmacyId, boolean dispensed) {}
    public record BillRow(Long id, String billNo, Long patientId, String patientName, String visitNo, BigDecimal total, String payMethod, String status,
                          LocalDateTime paidAt, String cashierName, LocalDateTime refundedAt, String refundReason, String dispenseStatus, String postStatus,
                          LocalDateTime postedAt, List<ItemRow> items) {}
    public record BatchDetail(BatchRow batch, List<ManifestRow> manifest, List<BillRow> bills, List<PatientCheck> patients, List<StockShort> shortages,
                              List<PriceDiff> priceDiffs, List<String> blockers) {}
    public record ResolveForm(String action, Long patientId) {}
    public record PostResult(int posted, int patientsCreated, int stockLines) {}
    public record ReconRow(Long cashierId, String cashierName, String payMethod, int declaredPaidCount, BigDecimal declaredPaid, int declaredRefundCount,
                           BigDecimal declaredRefund, int receivedPaidCount, BigDecimal receivedPaid, int receivedRefundCount, BigDecimal receivedRefund,
                           int postedPaidCount, BigDecimal postedPaid, boolean match) {}
    public record Recon(String serverCode, String latestBatchNo, LocalDateTime declaredAt, int issuedCount, int receivedCount, int postedCount, int pendingCount,
                        String billMin, String billMax, int gapCount, List<String> gaps, List<ReconRow> rows, boolean balanced) {}
    public record ServerRow(String serverCode, LocalDateTime lastSnapshotAt, String lastSnapshotCounts, LocalDateTime lastUploadAt, int batches,
                            int receivedBills, int pendingBills) {}
    public record LogRow(Long id, String kind, String serverCode, boolean ok, LocalDateTime createdAt, LocalDateTime generatedAt, String counts, String message,
                         String clientIp) {}
    /** 已入账应急收费的收入行（运营报表并入门诊收入，来源 EMG）。 */
    public record IncomeRow(LocalDate day, Long deptId, Long execDeptId, Long doctorId, String feeCategory, String itemType, String itemCode, String itemName,
                            BigDecimal qty, BigDecimal amount) {}

    private final EmgMainService main;
    private final SmCrypto crypto;
    private final PatientService patients;
    private final StockService stock;
    private final PriceService prices;
    private final DeptService depts;
    private final PatientMapper ePatients;
    private final VisitMapper eVisits;
    private final BillMapper eBills;
    private final BillItemMapper eItems;
    private final BatchMapper batches;
    private final ManifestMapper manifests;
    private final SyncLogMapper logs;

    public EmgAdminService(EmgMainService main, SmCrypto crypto, PatientService patients, StockService stock, PriceService prices, DeptService depts,
                           PatientMapper ePatients, VisitMapper eVisits, BillMapper eBills, BillItemMapper eItems, BatchMapper batches,
                           ManifestMapper manifests, SyncLogMapper logs) {
        this.main = main; this.crypto = crypto; this.patients = patients; this.stock = stock; this.prices = prices; this.depts = depts;
        this.ePatients = ePatients; this.eVisits = eVisits; this.eBills = eBills; this.eItems = eItems; this.batches = batches; this.manifests = manifests;
        this.logs = logs;
    }

    // ================================================================ 列表

    public List<ServerRow> servers() {
        Map<String, ServerRow> m = new TreeMap<>();
        for (SyncLog l : logs.selectList(new LambdaQueryWrapper<SyncLog>().eq(SyncLog::getKind, "SNAPSHOT_SERVED").eq(SyncLog::getOk, 1)
                .orderByAsc(SyncLog::getCreatedAt)))
            m.put(l.getServerCode(), new ServerRow(l.getServerCode(), l.getCreatedAt(), l.getCounts(), null, 0, 0, 0));
        Map<String, List<Batch>> bm = batches.selectList(null).stream().collect(Collectors.groupingBy(Batch::getServerCode));
        Map<String, List<Bill>> billm = eBills.selectList(null).stream().collect(Collectors.groupingBy(Bill::getServerCode));
        Set<String> codes = new TreeSet<>(m.keySet());
        codes.addAll(bm.keySet());
        List<ServerRow> out = new ArrayList<>();
        for (String c : codes) {
            ServerRow s = m.get(c);
            List<Batch> bs = bm.getOrDefault(c, List.of());
            List<Bill> bl = billm.getOrDefault(c, List.of());
            out.add(new ServerRow(c, s == null ? null : s.lastSnapshotAt(), s == null ? null : s.lastSnapshotCounts(),
                    bs.stream().map(Batch::getReceivedAt).filter(Objects::nonNull).max(LocalDateTime::compareTo).orElse(null), bs.size(), bl.size(),
                    (int) bl.stream().filter(b -> "PENDING".equals(b.getPostStatus())).count()));
        }
        return out;
    }

    public List<LogRow> logs(String serverCode, int limit) {
        return logs.selectList(new LambdaQueryWrapper<SyncLog>().eq(serverCode != null && !serverCode.isBlank(), SyncLog::getServerCode, serverCode)
                        .in(SyncLog::getKind, "SNAPSHOT_SERVED", "UPLOAD_RECEIVED").orderByDesc(SyncLog::getCreatedAt).last("LIMIT " + Math.min(Math.max(limit, 1), 500)))
                .stream().map(l -> new LogRow(l.getId(), l.getKind(), l.getServerCode(), Integer.valueOf(1).equals(l.getOk()), l.getCreatedAt(), l.getGeneratedAt(),
                        l.getCounts(), l.getMessage(), l.getClientIp())).toList();
    }

    public List<BatchRow> batches(String serverCode, String status) {
        List<Batch> bs = batches.selectList(new LambdaQueryWrapper<Batch>().eq(serverCode != null && !serverCode.isBlank(), Batch::getServerCode, serverCode)
                .eq(status != null && !status.isBlank(), Batch::getStatus, status).orderByDesc(Batch::getReceivedAt).last("LIMIT 300"));
        Map<Long, Long> pending = new HashMap<>();
        if (!bs.isEmpty())
            eBills.selectList(new LambdaQueryWrapper<Bill>().in(Bill::getBatchId, bs.stream().map(Batch::getId).toList()).eq(Bill::getPostStatus, "PENDING"))
                    .forEach(b -> pending.merge(b.getBatchId(), 1L, Long::sum));
        return bs.stream().map(b -> row(b, pending.getOrDefault(b.getId(), 0L).intValue())).toList();
    }

    private static BatchRow row(Batch b, int pending) {
        return new BatchRow(b.getId(), b.getServerCode(), b.getBatchNo(), b.getBillCount(), b.getPaidAmount(), b.getRefundAmount(), b.getStatus(), b.getSentAt(),
                b.getUploaderName(), b.getReceivedAt(), b.getPostedAt(), b.getPostedByName(), b.getMessage(), pending);
    }

    private Batch batch(Long id) {
        Batch b = batches.selectById(id);
        if (b == null) throw new BizException("emg.batchNotFound");
        return b;
    }

    // ================================================================ 批次明细与差异检查

    public BatchDetail detail(Long id) {
        Batch b = batch(id);
        List<Bill> bs = eBills.selectList(new LambdaQueryWrapper<Bill>().eq(Bill::getBatchId, id).orderByAsc(Bill::getBillNo));
        Map<Long, List<BillItem>> im = bs.isEmpty() ? Map.of() : eItems.selectList(new LambdaQueryWrapper<BillItem>()
                .in(BillItem::getBillId, bs.stream().map(Bill::getId).toList())).stream().collect(Collectors.groupingBy(BillItem::getBillId));
        Map<Long, Patient_> pm = patientsOf(bs);
        Set<Long> vids = bs.stream().map(Bill::getVisitId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Visit> vm = vids.isEmpty() ? Map.of() : eVisits.selectBatchIds(vids).stream().collect(Collectors.toMap(Visit::getId, Function.identity()));
        List<BillRow> rows = bs.stream().map(x -> new BillRow(x.getId(), x.getBillNo(), x.getPatientId(),
                pm.containsKey(x.getPatientId()) ? pm.get(x.getPatientId()).p().getName() : null, x.getVisitId() == null || !vm.containsKey(x.getVisitId()) ? null
                : vm.get(x.getVisitId()).getVisitNo(), x.getTotal(), x.getPayMethod(), x.getStatus(), x.getPaidAt(), x.getCashierName(), x.getRefundedAt(),
                x.getRefundReason(), x.getDispenseStatus(), x.getPostStatus(), x.getPostedAt(),
                im.getOrDefault(x.getId(), List.of()).stream().map(i -> new ItemRow(i.getKind(), i.getItemCode(), i.getItemName(), i.getItemNameEn(), i.getSpec(),
                        i.getUnit(), i.getPrice(), i.getQty(), i.getAmount(), i.getPharmacyId(), Integer.valueOf(1).equals(i.getDispensed()))).toList())).toList();
        List<Bill> pending = bs.stream().filter(x -> "PENDING".equals(x.getPostStatus())).toList();
        Map<Long, Long> billCount = pending.stream().collect(Collectors.groupingBy(Bill::getPatientId, Collectors.counting()));
        List<PatientCheck> checks = new ArrayList<>();
        for (Patient_ p : pm.values()) if (billCount.containsKey(p.p().getId())) checks.add(check(p, billCount.get(p.p().getId()).intValue()));
        checks.sort(Comparator.comparing(PatientCheck::state).thenComparing(PatientCheck::name));
        List<StockShort> shorts = shortages(id);
        List<PriceDiff> diffs = priceDiffs(pending, im);
        List<String> blockers = new ArrayList<>();
        if (checks.stream().anyMatch(c -> "UNRESOLVED".equals(c.state()) || "MISSING".equals(c.state()))) blockers.add("PATIENT");
        if (!shorts.isEmpty()) blockers.add("STOCK");
        if (pending.isEmpty()) blockers.add("NOTHING");
        List<ManifestRow> mf = manifests.selectList(new LambdaQueryWrapper<Manifest>().eq(Manifest::getBatchId, id)).stream()
                .map(m -> new ManifestRow(m.getCashierId(), m.getCashierName(), m.getPayMethod(), m.getPaidCount(), m.getPaidAmount(), m.getRefundCount(),
                        m.getRefundAmount())).toList();
        return new BatchDetail(row(b, pending.size()), mf, rows, checks, shorts, diffs, blockers);
    }

    /** 应急患者 + 解密后的证件号 / 手机号（只在服务端用于查重，不返回明文）。 */
    record Patient_(EmgEntities.Patient p, String idNo, String phone) {}

    private Map<Long, Patient_> patientsOf(List<Bill> bs) {
        if (bs.isEmpty()) return Map.of();
        return ePatients.selectBatchIds(bs.stream().map(Bill::getPatientId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(EmgEntities.Patient::getId, p -> new Patient_(p, crypto.decrypt(p.getIdNoEnc()), crypto.decrypt(p.getPhoneEnc()))));
    }

    /**
     * 患者状态：RESOLVED 已确认；AUTO 应急时选的是主索引患者且档案仍有效（入账时自动关联）；MISSING 主索引患者已不存在；
     * UNRESOLVED 应急新建、需人工确认（candidates 为疑似重复的已有档案，可能为空）。
     */
    PatientCheck check(Patient_ x, int billCount) {
        EmgEntities.Patient p = x.p();
        String idM = x.idNo() == null ? null : Masking.idNo(x.idNo()), phM = x.phone() == null ? null : Masking.phone(x.phone());
        String mainNo = null, resolvedNo = null, state;
        List<Candidate> cands = new ArrayList<>();
        if (p.getResolvedPatientId() != null) {
            Patient r = patients.mapByIds(List.of(p.getResolvedPatientId())).get(p.getResolvedPatientId());
            resolvedNo = r == null ? null : r.getPatientNo();
        }
        if (p.getResolveAction() != null) state = "RESOLVED";
        else if (p.getMainPatientId() != null) {
            Patient m = followMerge(p.getMainPatientId());
            if (m == null) state = "MISSING";
            else { state = "AUTO"; mainNo = m.getPatientNo(); }
        } else state = "UNRESOLVED";
        if (!"AUTO".equals(state) && !"RESOLVED".equals(state)
                || "RESOLVED".equals(state) && "NEW".equals(p.getResolveAction()) && p.getResolvedPatientId() == null) {
            for (DuplicateCandidate c : patients.findDuplicates(new DuplicateCheck(p.getName(), p.getGenderCode(), p.getBirthDate(), x.idNo(), x.phone()), null)) {
                PatientVO v = c.patient();
                cands.add(new Candidate(v.id(), v.patientNo(), v.name(), v.genderCode(), v.birthDate(), v.idNoMasked(), v.phoneMasked(), c.reason()));
            }
        }
        // 已有收费单入账且已落到主系统档案的患者不能再改（与 resolve 的校验一致）
        boolean locked = p.getResolvedPatientId() != null
                && eBills.selectCount(new LambdaQueryWrapper<Bill>().eq(Bill::getPatientId, p.getId()).eq(Bill::getPostStatus, "POSTED")) > 0;
        return new PatientCheck(p.getId(), p.getName(), p.getGenderCode(), p.getBirthDate(), idM, phM, p.getMainPatientId(), mainNo, state, p.getResolveAction(),
                p.getResolvedPatientId(), resolvedNo, cands, billCount, locked);
    }

    /** 已合并的档案取合并后的目标；不存在或已停用返回 null。 */
    private Patient followMerge(Long id) {
        Patient m = patients.mapByIds(List.of(id)).get(id);
        int guard = 0;
        while (m != null && m.getMergedIntoId() != null && guard++ < 5) m = patients.mapByIds(List.of(m.getMergedIntoId())).get(m.getMergedIntoId());
        return m == null || m.getMergedIntoId() != null || !Integer.valueOf(1).equals(m.getStatus()) ? null : m;
    }

    List<StockShort> shortages(Long batchId) {
        Map<String, BigDecimal> need = main.pendingDrugQty(batchId);
        if (need.isEmpty()) return List.of();
        Map<Long, Set<String>> byPh = new HashMap<>();
        need.keySet().forEach(k -> byPh.computeIfAbsent(Long.valueOf(k.substring(0, k.indexOf('|'))), x -> new TreeSet<>()).add(k.substring(k.indexOf('|') + 1)));
        Map<String, String> names = new HashMap<>();
        for (BillItem i : eItems.selectList(new LambdaQueryWrapper<BillItem>().eq(BillItem::getKind, "DRUG")
                .in(BillItem::getItemCode, need.keySet().stream().map(k -> k.substring(k.indexOf('|') + 1)).collect(Collectors.toSet())).last("LIMIT 1000")))
            names.putIfAbsent(i.getItemCode(), i.getItemName());
        List<StockShort> out = new ArrayList<>();
        for (var e : byPh.entrySet()) {
            Map<String, BigDecimal> avail = stock.available(e.getKey(), e.getValue());
            Dept ph = null;
            try { ph = depts.get(e.getKey()); } catch (BizException ignored) { }
            for (String code : e.getValue()) {
                BigDecimal q = need.get(e.getKey() + "|" + code), a = avail.getOrDefault(code, BigDecimal.ZERO);
                if (a.compareTo(q) < 0)
                    out.add(new StockShort(e.getKey(), ph == null ? null : ph.getName(), ph == null ? null : ph.getNameEn(), code, names.get(code), q, a.max(BigDecimal.ZERO)));
            }
        }
        out.sort(Comparator.comparing(StockShort::drugCode));
        return out;
    }

    /** 应急收费价格与收费当时主系统有效价格不同的明细（只提示，按应急实收入账）。 */
    List<PriceDiff> priceDiffs(List<Bill> pending, Map<Long, List<BillItem>> im) {
        List<PriceDiff> out = new ArrayList<>();
        for (Bill b : pending)
            for (BillItem i : im.getOrDefault(b.getId(), List.of())) {
                String type = "DRUG".equals(i.getKind()) ? "DRUG" : "CHARGE";
                Price p = prices.priceAt(type, i.getItemCode(), b.getPaidAt());
                BigDecimal mp = p == null ? null : p.getUnitPrice();
                if (mp == null || mp.compareTo(i.getPrice()) != 0) out.add(new PriceDiff(b.getBillNo(), i.getKind(), i.getItemCode(), i.getItemName(), i.getPrice(), mp));
            }
        return out;
    }

    // ================================================================ 患者确认与入账

    @Transactional
    public PatientCheck resolve(Long emgPatientId, ResolveForm f) {
        EmgEntities.Patient p = ePatients.selectById(emgPatientId);
        if (p == null) throw new BizException("emg.patientNotFound");
        if (f == null || !List.of("LINK", "NEW", "RESET").contains(f.action())) throw new BizException("emg.resolveInvalid");
        if (eBills.selectCount(new LambdaQueryWrapper<Bill>().eq(Bill::getPatientId, emgPatientId).eq(Bill::getPostStatus, "POSTED")) > 0
                && p.getResolvedPatientId() != null) throw new BizException("emg.patientPosted");
        switch (f.action()) {
            case "LINK" -> {
                if (f.patientId() == null || followMerge(f.patientId()) == null || !followMerge(f.patientId()).getId().equals(f.patientId()))
                    throw new BizException("emg.linkInvalid");
                p.setResolveAction("LINK"); p.setResolvedPatientId(f.patientId());
            }
            case "NEW" -> { p.setResolveAction("NEW"); p.setResolvedPatientId(null); }
            default -> { p.setResolveAction(null); p.setResolvedPatientId(null); }
        }
        if (ePatients.updateById(p) == 0) throw new BizException("error.concurrentUpdate");
        long n = eBills.selectCount(new LambdaQueryWrapper<Bill>().eq(Bill::getPatientId, emgPatientId).eq(Bill::getPostStatus, "PENDING"));
        return check(new Patient_(p, crypto.decrypt(p.getIdNoEnc()), crypto.decrypt(p.getPhoneEnc())), (int) n);
    }

    /** 整批入账。任何患者未确认或库存不足时不入账。 */
    @Transactional
    public PostResult post(Long batchId) {
        Batch b = batch(batchId);
        List<Bill> pending = eBills.selectList(new LambdaQueryWrapper<Bill>().eq(Bill::getBatchId, batchId).eq(Bill::getPostStatus, "PENDING")
                .orderByAsc(Bill::getBillNo));
        if (pending.isEmpty()) throw new BizException("emg.nothingToPost");
        Map<Long, Patient_> pm = patientsOf(pending);
        // 1. 患者
        Map<Long, Long> target = new HashMap<>();
        for (Patient_ x : pm.values()) {
            EmgEntities.Patient p = x.p();
            if ("LINK".equals(p.getResolveAction())) {
                if (followMerge(p.getResolvedPatientId()) == null) throw new BizException("emg.unresolved", p.getName());
                target.put(p.getId(), p.getResolvedPatientId());
            } else if ("NEW".equals(p.getResolveAction())) {
                // 已在之前的批次新建过档案的，后续批次直接入到该档案（DEF-031：曾重复建档报"该身份证号已建档"）
                if (p.getResolvedPatientId() == null) target.put(p.getId(), null);
                else {
                    Patient m = followMerge(p.getResolvedPatientId());
                    if (m == null) throw new BizException("emg.unresolved", p.getName());
                    target.put(p.getId(), m.getId());
                }
            } else if (p.getMainPatientId() != null && followMerge(p.getMainPatientId()) != null) {
                target.put(p.getId(), followMerge(p.getMainPatientId()).getId());
            } else throw new BizException("emg.unresolved", p.getName());
        }
        // 2. 库存
        List<StockShort> shorts = shortages(batchId);
        if (!shorts.isEmpty()) throw new BizException("emg.stockShort", shorts.stream().map(s -> s.drugName() == null ? s.drugCode() : s.drugName())
                .distinct().collect(Collectors.joining("、")));
        int created = 0;
        for (Patient_ x : pm.values()) {
            EmgEntities.Patient p = x.p();
            if (target.get(p.getId()) != null) {
                Long t = target.get(p.getId());
                if ("NEW".equals(p.getResolveAction())) {
                    // 之前批次新建的档案：保留"新建档案"的选择；档案已被合并时改记合并后的档案
                    if (!t.equals(p.getResolvedPatientId())) { p.setResolvedPatientId(t); ePatients.updateById(p); }
                } else if (!"LINK".equals(p.getResolveAction())) {
                    p.setResolveAction("LINK"); p.setResolvedPatientId(t); ePatients.updateById(p);
                }
                continue;
            }
            PatientVO v = patients.create(new PatientForm(p.getName(), p.getGenderCode(), p.getBirthDate(), x.idNo() == null ? null : "01", x.idNo(), x.phone(),
                    null, null, null, null, null, null, null, null, null, null, null, "EMG " + p.getServerCode(), null, null));
            p.setResolvedPatientId(v.id());
            ePatients.updateById(p);
            target.put(p.getId(), v.id());
            created++;
        }
        // 3. 补扣药房库存（已退费的单不扣）
        int lines = 0;
        Map<Long, List<BillItem>> im = eItems.selectList(new LambdaQueryWrapper<BillItem>().in(BillItem::getBillId, pending.stream().map(Bill::getId).toList()))
                .stream().collect(Collectors.groupingBy(BillItem::getBillId));
        for (Bill x : pending) {
            if ("PAID".equals(x.getStatus()))
                for (BillItem i : im.getOrDefault(x.getId(), List.of()))
                    if ("DRUG".equals(i.getKind())) {
                        stock.dispense(i.getPharmacyId(), i.getItemCode(), i.getQty(), StockLog.EMG_DISPENSE, "EMG", i.getId(), x.getBillNo(),
                                "应急发药回传 " + x.getServerCode(), null);
                        lines++;
                    }
        }
        // 4. 标记入账
        String who = CurrentUser.get().displayName();
        LocalDateTime now = LocalDateTime.now();
        for (Bill x : pending) {
            Bill fresh = eBills.selectById(x.getId());
            fresh.setPostStatus("POSTED"); fresh.setPostedAt(now); fresh.setPostedByName(who);
            if (eBills.updateById(fresh) == 0) throw new BizException("error.concurrentUpdate");
        }
        b.setStatus("POSTED"); b.setPostedAt(now); b.setPostedByName(who);
        if (batches.updateById(b) == 0) throw new BizException("error.concurrentUpdate");
        return new PostResult(pending.size(), created, lines);
    }

    // ================================================================ 对账

    public Recon recon(String serverCode) {
        if (serverCode == null || serverCode.isBlank()) throw new BizException("emg.badServerCode");
        Batch latest = batches.selectOne(new LambdaQueryWrapper<Batch>().eq(Batch::getServerCode, serverCode).orderByDesc(Batch::getReceivedAt).last("LIMIT 1"));
        List<Bill> bs = eBills.selectList(new LambdaQueryWrapper<Bill>().eq(Bill::getServerCode, serverCode));
        List<Manifest> declared = latest == null ? List.of() : manifests.selectList(new LambdaQueryWrapper<Manifest>().eq(Manifest::getBatchId, latest.getId()));
        Map<String, ManifestRow> rec = new LinkedHashMap<>(), posted = new LinkedHashMap<>();
        for (ManifestRow r : EmgPayload.manifest(bs)) rec.put(key(r.cashierName(), r.payMethod()), r);
        for (ManifestRow r : EmgPayload.manifest(bs.stream().filter(x -> "POSTED".equals(x.getPostStatus())).toList())) posted.put(key(r.cashierName(), r.payMethod()), r);
        Map<String, Manifest> dec = new LinkedHashMap<>();
        declared.forEach(m -> dec.put(key(m.getCashierName(), m.getPayMethod()), m));
        Set<String> keys = new TreeSet<>(dec.keySet());
        keys.addAll(rec.keySet());
        List<ReconRow> rows = new ArrayList<>();
        boolean balanced = true;
        for (String k : keys) {
            Manifest d = dec.get(k);
            ManifestRow r = rec.get(k), p = posted.get(k);
            String[] parts = k.split("\\|", -1);
            int dpc = d == null ? 0 : d.getPaidCount(), drc = d == null ? 0 : d.getRefundCount(), rpc = r == null ? 0 : r.paidCount(), rrc = r == null ? 0 : r.refundCount();
            BigDecimal dp = d == null ? BigDecimal.ZERO : d.getPaidAmount(), dr = d == null ? BigDecimal.ZERO : d.getRefundAmount();
            BigDecimal rp = r == null ? BigDecimal.ZERO : r.paidAmount(), rr = r == null ? BigDecimal.ZERO : r.refundAmount();
            boolean match = dpc == rpc && drc == rrc && dp.compareTo(rp) == 0 && dr.compareTo(rr) == 0;
            balanced &= match;
            rows.add(new ReconRow(d != null ? d.getCashierId() : r.cashierId(), parts[0], parts[1], dpc, dp, drc, dr, rpc, rp, rrc, rr,
                    p == null ? 0 : p.paidCount(), p == null ? BigDecimal.ZERO : p.paidAmount(), match));
        }
        List<String> nos = bs.stream().map(Bill::getBillNo).toList();
        String min = latest == null ? null : latest.getBillMin(), max = latest == null ? null : latest.getBillMax();
        int gapCount = EmgPayload.gapCount(nos, EmgPayload.BILL_PREFIX, serverCode, min, max);
        List<String> gaps = EmgPayload.gaps(nos, EmgPayload.BILL_PREFIX, serverCode, min, max, 6, 100);
        int postedCount = (int) bs.stream().filter(x -> "POSTED".equals(x.getPostStatus())).count();
        int issued = latest == null || latest.getIssuedCount() == null ? bs.size() : latest.getIssuedCount();
        balanced &= gapCount == 0 && issued == bs.size() && postedCount == bs.size();
        return new Recon(serverCode, latest == null ? null : latest.getBatchNo(), latest == null ? null : latest.getSentAt(), issued, bs.size(), postedCount,
                bs.size() - postedCount, min, max, gapCount, gaps, rows, balanced);
    }

    private static String key(String cashier, String method) { return (cashier == null ? "" : cashier) + "|" + method; }

    // ================================================================ 收入（并入运营报表）

    public List<IncomeRow> income(LocalDate from, LocalDate to) {
        LocalDateTime f = from.atStartOfDay(), t = to.plusDays(1).atStartOfDay();
        List<Bill> bs = eBills.selectList(new LambdaQueryWrapper<Bill>().eq(Bill::getPostStatus, "POSTED")
                .and(w -> w.and(x -> x.ge(Bill::getPaidAt, f).lt(Bill::getPaidAt, t)).or(x -> x.ge(Bill::getRefundedAt, f).lt(Bill::getRefundedAt, t))));
        if (bs.isEmpty()) return List.of();
        Map<Long, List<BillItem>> im = eItems.selectList(new LambdaQueryWrapper<BillItem>().in(BillItem::getBillId, bs.stream().map(Bill::getId).toList()))
                .stream().collect(Collectors.groupingBy(BillItem::getBillId));
        List<IncomeRow> out = new ArrayList<>();
        for (Bill b : bs)
            for (BillItem i : im.getOrDefault(b.getId(), List.of())) {
                String type = "DRUG".equals(i.getKind()) ? "DRUG" : "CHARGE";
                Long exec = "DRUG".equals(i.getKind()) ? i.getPharmacyId() : b.getDeptId();
                if (!b.getPaidAt().isBefore(f) && b.getPaidAt().isBefore(t))
                    out.add(new IncomeRow(b.getPaidAt().toLocalDate(), b.getDeptId(), exec, b.getDoctorId(), i.getFeeCategory(), type, i.getItemCode(),
                            i.getItemName(), i.getQty(), i.getAmount()));
                if (b.getRefundedAt() != null && !b.getRefundedAt().isBefore(f) && b.getRefundedAt().isBefore(t))
                    out.add(new IncomeRow(b.getRefundedAt().toLocalDate(), b.getDeptId(), exec, b.getDoctorId(), i.getFeeCategory(), type, i.getItemCode(),
                            i.getItemName(), i.getQty().negate(), i.getAmount().negate()));
            }
        return out;
    }
}
