package com.his.emg;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.PriceCalc;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.common.util.IdCard;
import com.his.common.util.Masking;
import com.his.common.util.PhoneNo;
import com.his.emg.EmgEntities.*;
import com.his.emg.EmgPayload.*;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 应急服务器上的业务（EMG-02）：挂号、收费、退费、发药，单据用独立号段（YJ/YG + 服务器编码 + 流水）；
 * 数据回传（EMG-03 应急侧）：操作员勾选收费单上传；应急汇总（EMG-04 应急侧）：按收费员 × 支付方式。
 * 库存、价格、号源以最近一次快照为准；库存不足只提醒（应急期间以实物为准），回传后由主系统列出冲突。
 */
@Service
public class EmgLocalService {
    public record NewPatient(String name, String genderCode, LocalDate birthDate, String idNo, String phone) {}
    public record PatientRef(Long mainPatientId, Long emgPatientId, NewPatient newPatient) {}
    public record PatientHit(String source, Long mainPatientId, Long emgPatientId, String patientNo, String name, String genderCode, LocalDate birthDate,
                             String idNoMasked, String phoneMasked, boolean allergy, boolean temporary) {}
    public record DeptOpt(Long id, String code, String name, String nameEn, String unitType) {}
    public record Options(String serverCode, List<DeptOpt> depts, List<DeptOpt> pharmacies, List<String> payMethods, LocalDateTime snapshotAt) {}
    public record ScheduleRow(Long id, Long deptId, String deptName, String deptNameEn, Long doctorId, String doctorName, String doctorNameEn,
                              String titleCode, LocalDate workDate, String period, String startTime, String endTime, String clinicType,
                              String chargeItemCode, String chargeItemName, String chargeItemNameEn, BigDecimal fee, int capacity, int used,
                              int localUsed, int remaining, String status) {}
    public record StockAt(Long pharmacyId, BigDecimal qty) {}
    public record ItemHit(String itemType, String code, String name, String nameEn, String spec, String unit, String feeCategory, BigDecimal price,
                          Integer qtyDecimals, List<StockAt> stock) {}
    public record RegForm(PatientRef patient, Long scheduleId, String payMethod, String payRef) {}
    public record Line(String kind, String code, BigDecimal qty, Long pharmacyId) {}
    public record ChargeForm(PatientRef patient, Long visitId, Long deptId, Long doctorId, List<Line> lines, String payMethod, String payRef) {}
    public record StockWarn(String code, String name, Long pharmacyId, BigDecimal need, BigDecimal available) {}
    public record ItemVO(Long id, String kind, String code, String name, String nameEn, String spec, String unit, BigDecimal price, BigDecimal qty,
                         BigDecimal amount, Long pharmacyId, String pharmacyName, String pharmacyNameEn, boolean dispensed, LocalDateTime dispensedAt,
                         String dispensedByName) {}
    public record BillVO(Long id, String billNo, Long patientId, String patientName, String genderCode, LocalDate birthDate, String patientNo,
                         String visitNo, Long deptId, String deptName, String deptNameEn, String doctorName, String doctorNameEn, BigDecimal total,
                         String payMethod, String payRef, String status, LocalDateTime paidAt, String cashierName, LocalDateTime refundedAt,
                         String refundByName, String refundReason, String dispenseStatus, String uploadStatus, LocalDateTime uploadedAt,
                         List<ItemVO> items, List<StockWarn> warnings) {}
    public record VisitVO(Long id, String visitNo, Long patientId, String patientName, Long deptId, String deptName, String deptNameEn, Long doctorId,
                          String doctorName, String doctorNameEn, LocalDateTime visitAt, String status) {}
    public record Summary(LocalDate from, LocalDate to, List<ManifestRow> rows, int paidCount, BigDecimal paidAmount, int refundCount, BigDecimal refundAmount,
                          int localCount, int uploadedCount, int pendingDispense) {}
    public record UploadRow(Long id, String billNo, String patientName, BigDecimal total, String payMethod, String status, LocalDateTime paidAt,
                            String cashierName, String dispenseStatus, boolean uploadable) {}
    public record UploadOutcome(String batchNo, int accepted, int duplicates, List<String> conflicts, int uploaded) {}

    private final EmgProps props;
    private final EmgSync sync;
    private final SmCrypto crypto;
    private final SeqService seq;
    private final SnapDeptMapper sDepts;
    private final SnapStaffMapper sStaff;
    private final SnapItemMapper sItems;
    private final SnapStockMapper sStock;
    private final SnapPatientMapper sPatients;
    private final SnapScheduleMapper sSchedules;
    private final PatientMapper patients;
    private final VisitMapper visits;
    private final BillMapper bills;
    private final BillItemMapper items;
    private final BatchMapper batches;
    private final TransactionTemplate tx;

    public EmgLocalService(EmgProps props, EmgSync sync, SmCrypto crypto, SeqService seq, SnapDeptMapper sDepts, SnapStaffMapper sStaff, SnapItemMapper sItems,
                           SnapStockMapper sStock, SnapPatientMapper sPatients, SnapScheduleMapper sSchedules, PatientMapper patients, VisitMapper visits,
                           BillMapper bills, BillItemMapper items, BatchMapper batches, TransactionTemplate tx) {
        this.props = props; this.sync = sync; this.crypto = crypto; this.seq = seq; this.sDepts = sDepts; this.sStaff = sStaff; this.sItems = sItems;
        this.sStock = sStock; this.sPatients = sPatients; this.sSchedules = sSchedules; this.patients = patients; this.visits = visits; this.bills = bills;
        this.items = items; this.batches = batches; this.tx = tx;
    }

    private void requireEmergency() { if (!props.emergency()) throw new BizException("emg.notEmergency"); }
    private String code() { return props.serverCode(); }

    // ================================================================ 基础数据

    public Options options() {
        requireEmergency();
        List<DeptOpt> all = sDepts.selectList(new LambdaQueryWrapper<SnapDept>().orderByAsc(SnapDept::getCode)).stream()
                .map(d -> new DeptOpt(d.getId(), d.getCode(), d.getName(), d.getNameEn(), d.getUnitType())).toList();
        return new Options(code(), all.stream().filter(d -> "DEPT".equals(d.unitType()) || "EXEC".equals(d.unitType())).toList(),
                all.stream().filter(d -> "PHARMACY".equals(d.unitType())).toList(), EmgPayload.PAY_METHODS, sync.status().snapshotAt());
    }

    private Map<Long, SnapDept> deptMap() { return sDepts.selectList(null).stream().collect(Collectors.toMap(SnapDept::getId, Function.identity())); }
    private Map<Long, SnapStaff> staffMap() { return sStaff.selectList(null).stream().collect(Collectors.toMap(SnapStaff::getId, Function.identity())); }

    // ================================================================ 患者

    /** 检索：主索引快照（姓名 / 拼音 / 病历号 / 医保号，或完整身份证号 / 手机号）+ 本服务器新建的应急患者。 */
    public List<PatientHit> searchPatients(String keyword) {
        requireEmergency();
        String k = keyword == null ? "" : keyword.trim();
        if (k.length() < 2) throw new BizException("emg.keywordShort");
        List<PatientHit> out = new ArrayList<>();
        Set<Long> linked = new HashSet<>();
        String idHash = IdCard.isValid(k) ? crypto.hash(IdCard.normalize(k)) : null;
        String phoneHash = PhoneNo.isValid(k) ? crypto.hash(PhoneNo.normalize(k)) : null;
        LambdaQueryWrapper<SnapPatient> w = new LambdaQueryWrapper<>();
        if (idHash != null) w.eq(SnapPatient::getIdNoHash, idHash);
        else if (phoneHash != null) w.eq(SnapPatient::getPhoneHash, phoneHash);
        else w.and(x -> x.like(SnapPatient::getName, k).or().likeRight(SnapPatient::getPinyin, k.toUpperCase()).or().eq(SnapPatient::getPatientNo, k)
                .or().eq(SnapPatient::getInsuranceNo, k));
        for (SnapPatient p : sPatients.selectList(w.last("LIMIT 30"))) {
            out.add(new PatientHit("MAIN", p.getId(), null, p.getPatientNo(), p.getName(), p.getGenderCode(), p.getBirthDate(), p.getIdNoMasked(),
                    p.getPhoneMasked(), Integer.valueOf(1).equals(p.getAllergy()), Integer.valueOf(1).equals(p.getTemporary())));
            linked.add(p.getId());
        }
        LambdaQueryWrapper<Patient> lw = new LambdaQueryWrapper<Patient>().isNull(Patient::getMainPatientId);
        if (idHash != null) lw.eq(Patient::getIdNoHash, idHash);
        else if (phoneHash != null) lw.eq(Patient::getPhoneHash, phoneHash);
        else lw.like(Patient::getName, k);
        for (Patient p : patients.selectList(lw.orderByDesc(Patient::getCreatedAt).last("LIMIT 20")))
            out.add(new PatientHit("EMG", null, p.getId(), null, p.getName(), p.getGenderCode(), p.getBirthDate(),
                    Masking.idNo(crypto.decrypt(p.getIdNoEnc())), Masking.phone(crypto.decrypt(p.getPhoneEnc())), false, false));
        return out;
    }

    /** 选中主索引患者、本地应急患者，或新建应急患者，返回 emg_patient。 */
    Patient resolvePatient(PatientRef ref) {
        if (ref == null) throw new BizException("emg.patientRequired");
        if (ref.emgPatientId() != null) {
            Patient p = patients.selectById(ref.emgPatientId());
            if (p == null || !code().equals(p.getServerCode())) throw new BizException("emg.patientRequired");
            return p;
        }
        if (ref.mainPatientId() != null) {
            Patient p = patients.selectOne(new LambdaQueryWrapper<Patient>().eq(Patient::getServerCode, code()).eq(Patient::getMainPatientId, ref.mainPatientId())
                    .last("LIMIT 1"));
            if (p != null) return p;
            SnapPatient s = sPatients.selectById(ref.mainPatientId());
            if (s == null) throw new BizException("emg.patientRequired");
            p = new Patient();
            p.setServerCode(code()); p.setMainPatientId(s.getId()); p.setName(s.getName()); p.setGenderCode(s.getGenderCode()); p.setBirthDate(s.getBirthDate());
            p.setIdNoHash(s.getIdNoHash()); p.setPhoneHash(s.getPhoneHash());
            patients.insert(p);
            return p;
        }
        NewPatient n = ref.newPatient();
        if (n == null || n.name() == null || n.name().isBlank() || n.name().trim().length() > 50) throw new BizException("emg.patientRequired");
        if (n.genderCode() == null || n.genderCode().isBlank()) throw new BizException("emg.genderRequired");
        if (n.idNo() != null && !n.idNo().isBlank() && !IdCard.isValid(n.idNo())) throw new BizException("emg.idInvalid");
        if (n.phone() != null && !n.phone().isBlank() && !PhoneNo.isValid(n.phone())) throw new BizException("emg.phoneInvalid");
        if (n.birthDate() != null && n.birthDate().isAfter(LocalDate.now())) throw new BizException("emg.birthFuture");
        Patient p = new Patient();
        p.setServerCode(code()); p.setName(n.name().trim()); p.setGenderCode(n.genderCode());
        LocalDate birth = n.birthDate();
        if (n.idNo() != null && !n.idNo().isBlank()) {
            String id = IdCard.normalize(n.idNo());
            p.setIdNoEnc(crypto.encrypt(id)); p.setIdNoHash(crypto.hash(id));
            if (birth == null) birth = IdCard.birthDate(id);
        }
        if (n.phone() != null && !n.phone().isBlank()) {
            String ph = PhoneNo.normalize(n.phone());
            p.setPhoneEnc(crypto.encrypt(ph)); p.setPhoneHash(crypto.hash(ph));
        }
        p.setBirthDate(birth);
        patients.insert(p);
        return p;
    }

    // ================================================================ 号源与挂号

    public List<ScheduleRow> schedules(LocalDate date) {
        requireEmergency();
        LocalDate d = date == null ? LocalDate.now() : date;
        List<SnapSchedule> list = sSchedules.selectList(new LambdaQueryWrapper<SnapSchedule>().eq(SnapSchedule::getWorkDate, d)
                .orderByAsc(SnapSchedule::getDeptId).orderByAsc(SnapSchedule::getStartTime));
        Map<Long, SnapDept> dm = deptMap();
        Map<Long, SnapStaff> sm = staffMap();
        Map<String, SnapItem> im = sItems.selectList(new LambdaQueryWrapper<SnapItem>().eq(SnapItem::getItemType, "CHARGE")).stream()
                .collect(Collectors.toMap(SnapItem::getCode, Function.identity(), (a, b) -> a));
        Map<Long, Long> local = new HashMap<>();
        if (!list.isEmpty())
            visits.selectList(new LambdaQueryWrapper<Visit>().in(Visit::getScheduleId, list.stream().map(SnapSchedule::getId).toList()).eq(Visit::getStatus, "VALID"))
                    .forEach(v -> local.merge(v.getScheduleId(), 1L, Long::sum));
        List<ScheduleRow> out = new ArrayList<>();
        for (SnapSchedule s : list) {
            SnapDept dept = dm.get(s.getDeptId());
            SnapStaff doc = s.getDoctorId() == null ? null : sm.get(s.getDoctorId());
            SnapItem it = s.getChargeItemCode() == null ? null : im.get(s.getChargeItemCode());
            int cap = s.getCapacity() == null ? 0 : s.getCapacity(), used = s.getUsed() == null ? 0 : s.getUsed(), lu = local.getOrDefault(s.getId(), 0L).intValue();
            out.add(new ScheduleRow(s.getId(), s.getDeptId(), dept == null ? null : dept.getName(), dept == null ? null : dept.getNameEn(), s.getDoctorId(),
                    doc == null ? null : doc.getName(), doc == null ? null : doc.getNameEn(), doc == null ? null : doc.getTitleCode(), s.getWorkDate(),
                    s.getPeriod(), s.getStartTime(), s.getEndTime(), s.getClinicType(), s.getChargeItemCode(), it == null ? null : it.getName(),
                    it == null ? null : it.getNameEn(), s.getFee(), cap, used, lu, Math.max(0, cap - used - lu), s.getStatus()));
        }
        return out;
    }

    private static String payMethod(String m) {
        if (!EmgPayload.PAY_METHODS.contains(m)) throw new BizException("emg.payMethodInvalid");
        return m;
    }

    private static String ref(String r) {
        if (r != null && r.length() > 64) throw new BizException("emg.tooLong", 64);
        return r == null || r.isBlank() ? null : r.trim();
    }

    @Transactional
    public BillVO register(RegForm f) {
        requireEmergency();
        if (f == null || f.scheduleId() == null) throw new BizException("emg.scheduleRequired");
        String pm = payMethod(f.payMethod());
        SnapSchedule s = sSchedules.selectById(f.scheduleId());
        if (s == null || !LocalDate.now().equals(s.getWorkDate())) throw new BizException("emg.scheduleRequired");
        if ("STOPPED".equals(s.getStatus())) throw new BizException("emg.scheduleStopped");
        SnapItem it = s.getChargeItemCode() == null ? null
                : sItems.selectOne(new LambdaQueryWrapper<SnapItem>().eq(SnapItem::getItemType, "CHARGE").eq(SnapItem::getCode, s.getChargeItemCode()));
        BigDecimal fee = s.getFee() != null ? s.getFee() : it == null ? null : it.getPrice();
        if (fee == null) throw new BizException("emg.noPrice", s.getChargeItemCode());
        Patient p = resolvePatient(f.patient());
        SessionUser u = CurrentUser.get();
        LocalDateTime now = LocalDateTime.now();
        Visit v = new Visit();
        v.setServerCode(code()); v.setVisitNo(EmgPayload.no(EmgPayload.VISIT_PREFIX, code(), seq.next("EMG_VISIT"))); v.setPatientId(p.getId());
        v.setDeptId(s.getDeptId()); v.setDoctorId(s.getDoctorId()); v.setScheduleId(s.getId()); v.setClinicType(s.getClinicType()); v.setVisitAt(now);
        v.setOperatorId(u.userId()); v.setOperatorName(u.displayName()); v.setStatus("VALID");
        visits.insert(v);
        Bill b = newBill(p, v.getId(), s.getDeptId(), s.getDoctorId(), pm, ref(f.payRef()), u, now);
        BillItem i = new BillItem();
        i.setBillId(b.getId()); i.setKind("REG"); i.setItemCode(s.getChargeItemCode() == null ? "REG" : s.getChargeItemCode());
        i.setItemName(it != null ? it.getName() : "挂号费"); i.setItemNameEn(it != null ? it.getNameEn() : "Registration Fee"); i.setUnit(it == null ? null : it.getUnit());
        i.setFeeCategory(it == null ? "CONSULT" : it.getFeeCategory()); i.setPrice(fee); i.setQty(BigDecimal.ONE); i.setAmount(PriceCalc.amount(fee, BigDecimal.ONE));
        i.setDispensed(0);
        items.insert(i);
        Bill fb = bills.selectById(b.getId());   // 先读后改（刚插入的对象没有 version）
        fb.setTotal(i.getAmount()); fb.setDispenseStatus("NONE");
        bills.updateById(fb);
        return bill(b.getId(), List.of());
    }

    private Bill newBill(Patient p, Long visitId, Long deptId, Long doctorId, String pm, String payRef, SessionUser u, LocalDateTime now) {
        Bill b = new Bill();
        b.setServerCode(code()); b.setBillNo(EmgPayload.no(EmgPayload.BILL_PREFIX, code(), seq.next("EMG_BILL"))); b.setPatientId(p.getId());
        b.setVisitId(visitId); b.setDeptId(deptId); b.setDoctorId(doctorId); b.setTotal(BigDecimal.ZERO); b.setPayMethod(pm); b.setPayRef(payRef);
        b.setStatus("PAID"); b.setPaidAt(now); b.setCashierId(u.userId()); b.setCashierName(u.displayName()); b.setDispenseStatus("NONE");
        b.setUploadStatus("LOCAL");
        bills.insert(b);
        return b;
    }

    public List<VisitVO> visitsToday(Long emgPatientId, Long mainPatientId) {
        requireEmergency();
        Set<Long> pids = new HashSet<>();
        if (emgPatientId != null) pids.add(emgPatientId);
        if (mainPatientId != null)
            patients.selectList(new LambdaQueryWrapper<Patient>().eq(Patient::getMainPatientId, mainPatientId)).forEach(p -> pids.add(p.getId()));
        LambdaQueryWrapper<Visit> w = new LambdaQueryWrapper<Visit>().ge(Visit::getVisitAt, LocalDate.now().atStartOfDay()).eq(Visit::getStatus, "VALID");
        if (emgPatientId != null || mainPatientId != null) { if (pids.isEmpty()) return List.of(); w.in(Visit::getPatientId, pids); }
        List<Visit> vs = visits.selectList(w.orderByDesc(Visit::getVisitAt).last("LIMIT 200"));
        Map<Long, Patient> pm = vs.isEmpty() ? Map.of() : patients.selectBatchIds(vs.stream().map(Visit::getPatientId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Patient::getId, Function.identity()));
        Map<Long, SnapDept> dm = deptMap();
        Map<Long, SnapStaff> sm = staffMap();
        return vs.stream().map(v -> {
            SnapDept d = dm.get(v.getDeptId());
            SnapStaff s = v.getDoctorId() == null ? null : sm.get(v.getDoctorId());
            Patient p = pm.get(v.getPatientId());
            return new VisitVO(v.getId(), v.getVisitNo(), v.getPatientId(), p == null ? null : p.getName(), v.getDeptId(), d == null ? null : d.getName(),
                    d == null ? null : d.getNameEn(), v.getDoctorId(), s == null ? null : s.getName(), s == null ? null : s.getNameEn(), v.getVisitAt(), v.getStatus());
        }).toList();
    }

    // ================================================================ 收费

    public List<ItemHit> searchItems(String keyword, String type) {
        requireEmergency();
        String k = keyword == null ? "" : keyword.trim();
        if (k.isEmpty()) return List.of();
        List<SnapItem> list = sItems.selectList(new LambdaQueryWrapper<SnapItem>().eq(type != null && !type.isBlank(), SnapItem::getItemType, type)
                .and(x -> x.likeRight(SnapItem::getCode, k).or().like(SnapItem::getName, k).or().likeRight(SnapItem::getPinyin, k.toUpperCase()))
                .orderByAsc(SnapItem::getItemType).orderByAsc(SnapItem::getCode).last("LIMIT 30"));
        Set<String> drugCodes = list.stream().filter(i -> "DRUG".equals(i.getItemType())).map(SnapItem::getCode).collect(Collectors.toSet());
        Map<String, List<StockAt>> st = new HashMap<>();
        if (!drugCodes.isEmpty()) {
            Map<String, BigDecimal> used = localDrugUse(null);
            for (SnapStock s : sStock.selectList(new LambdaQueryWrapper<SnapStock>().in(SnapStock::getDrugCode, drugCodes)))
                st.computeIfAbsent(s.getDrugCode(), c -> new ArrayList<>()).add(new StockAt(s.getPharmacyId(),
                        s.getQty().subtract(used.getOrDefault(s.getPharmacyId() + "|" + s.getDrugCode(), BigDecimal.ZERO))));
        }
        return list.stream().map(i -> new ItemHit(i.getItemType(), i.getCode(), i.getName(), i.getNameEn(), i.getSpec(), i.getUnit(), i.getFeeCategory(),
                i.getPrice(), i.getQtyDecimals(), st.getOrDefault(i.getCode(), List.of()))).toList();
    }

    /** 本地已收费（未退）、主系统快照尚未扣减的药品数量（药房|药品 → 数量）。 */
    Map<String, BigDecimal> localDrugUse(Long excludeBillId) {
        LocalDateTime snapAt = sync.status().snapshotAt();
        List<Bill> bs = bills.selectList(new LambdaQueryWrapper<Bill>().eq(Bill::getStatus, "PAID").ne(Bill::getDispenseStatus, "NONE")
                .ne(excludeBillId != null, Bill::getId, excludeBillId)
                .and(w -> {
                    w.eq(Bill::getUploadStatus, "LOCAL");
                    if (snapAt != null) w.or().gt(Bill::getUploadedAt, snapAt);
                }));
        Map<String, BigDecimal> m = new HashMap<>();
        if (bs.isEmpty()) return m;
        for (BillItem i : items.selectList(new LambdaQueryWrapper<BillItem>().in(BillItem::getBillId, bs.stream().map(Bill::getId).toList())
                .eq(BillItem::getKind, "DRUG")))
            m.merge(i.getPharmacyId() + "|" + i.getItemCode(), i.getQty(), BigDecimal::add);
        return m;
    }

    @Transactional
    public BillVO charge(ChargeForm f) {
        requireEmergency();
        if (f == null || f.lines() == null || f.lines().isEmpty()) throw new BizException("emg.linesRequired");
        if (f.lines().size() > 50) throw new BizException("emg.tooManyLines");
        String pm = payMethod(f.payMethod());
        Map<Long, SnapDept> dm = deptMap();
        Visit v = null;
        if (f.visitId() != null) {
            v = visits.selectById(f.visitId());
            if (v == null || !"VALID".equals(v.getStatus())) throw new BizException("emg.visitInvalid");
        }
        Long deptId = v != null ? v.getDeptId() : f.deptId();
        Long doctorId = v != null ? v.getDoctorId() : f.doctorId();
        if (deptId == null || !dm.containsKey(deptId)) throw new BizException("emg.deptRequired");
        // 校验明细
        List<BillItem> lines = new ArrayList<>();
        for (Line l : f.lines()) {
            if (l == null || !List.of("CHARGE", "DRUG").contains(l.kind()) || l.code() == null) throw new BizException("emg.itemInvalid");
            SnapItem it = sItems.selectOne(new LambdaQueryWrapper<SnapItem>().eq(SnapItem::getItemType, l.kind()).eq(SnapItem::getCode, l.code()));
            if (it == null) throw new BizException("emg.itemInvalid");
            if (l.qty() == null || l.qty().signum() <= 0 || l.qty().compareTo(BigDecimal.valueOf(9999)) > 0) throw new BizException("emg.qtyInvalid", it.getName());
            if (!PriceCalc.qtyAllowed(l.qty(), it.getQtyDecimals())) throw new BizException("emg.qtyInvalid", it.getName());
            if ("DRUG".equals(l.kind())) {
                SnapDept ph = l.pharmacyId() == null ? null : dm.get(l.pharmacyId());
                if (ph == null || !"PHARMACY".equals(ph.getUnitType())) throw new BizException("emg.pharmacyRequired", it.getName());
            }
            BillItem i = new BillItem();
            i.setKind(l.kind()); i.setItemCode(it.getCode()); i.setItemName(it.getName()); i.setItemNameEn(it.getNameEn()); i.setSpec(it.getSpec()); i.setUnit(it.getUnit());
            i.setFeeCategory(it.getFeeCategory()); i.setPrice(it.getPrice()); i.setQty(l.qty()); i.setAmount(PriceCalc.amount(it.getPrice(), l.qty()));
            i.setPharmacyId("DRUG".equals(l.kind()) ? l.pharmacyId() : null); i.setDispensed(0);
            lines.add(i);
        }
        Patient p;
        if (v != null && (f.patient() == null || (f.patient().emgPatientId() == null && f.patient().mainPatientId() == null && f.patient().newPatient() == null)))
            p = patients.selectById(v.getPatientId());
        else {
            p = resolvePatient(f.patient());
            if (v != null && !v.getPatientId().equals(p.getId())) throw new BizException("emg.visitInvalid");
        }
        List<StockWarn> warns = stockWarnings(lines, null);
        SessionUser u = CurrentUser.get();
        Bill b = newBill(p, v == null ? null : v.getId(), deptId, doctorId, pm, ref(f.payRef()), u, LocalDateTime.now());
        BigDecimal total = BigDecimal.ZERO;
        for (BillItem i : lines) { i.setBillId(b.getId()); items.insert(i); total = total.add(i.getAmount()); }
        Bill fb = bills.selectById(b.getId());   // 先读后改（刚插入的对象没有 version）
        fb.setTotal(total);
        fb.setDispenseStatus(lines.stream().anyMatch(i -> "DRUG".equals(i.getKind())) ? "PENDING" : "NONE");
        bills.updateById(fb);
        return bill(b.getId(), warns);
    }

    /** 快照可用量 - 本地已占用 < 需要量 → 提醒。 */
    List<StockWarn> stockWarnings(List<BillItem> lines, Long excludeBillId) {
        Map<String, BigDecimal> need = new LinkedHashMap<>();
        Map<String, String> names = new HashMap<>();
        for (BillItem i : lines) if ("DRUG".equals(i.getKind())) {
            String k = i.getPharmacyId() + "|" + i.getItemCode();
            need.merge(k, i.getQty(), BigDecimal::add);
            names.put(k, i.getItemName());
        }
        if (need.isEmpty()) return List.of();
        Map<String, BigDecimal> used = localDrugUse(excludeBillId);
        Map<String, BigDecimal> snap = new HashMap<>();
        for (SnapStock s : sStock.selectList(new LambdaQueryWrapper<SnapStock>().in(SnapStock::getDrugCode,
                need.keySet().stream().map(k -> k.substring(k.indexOf('|') + 1)).collect(Collectors.toSet()))))
            snap.put(s.getPharmacyId() + "|" + s.getDrugCode(), s.getQty());
        List<StockWarn> out = new ArrayList<>();
        need.forEach((k, q) -> {
            BigDecimal avail = snap.getOrDefault(k, BigDecimal.ZERO).subtract(used.getOrDefault(k, BigDecimal.ZERO));
            if (avail.compareTo(q) < 0) {
                int bar = k.indexOf('|');
                out.add(new StockWarn(k.substring(bar + 1), names.get(k), Long.valueOf(k.substring(0, bar)), q, avail.max(BigDecimal.ZERO)));
            }
        });
        return out;
    }

    public List<BillVO> list(LocalDate date, String status, String keyword, String dispense, Long pharmacyId) {
        requireEmergency();
        LocalDate d = date == null ? LocalDate.now() : date;
        LambdaQueryWrapper<Bill> w = new LambdaQueryWrapper<Bill>().ge(Bill::getPaidAt, d.atStartOfDay()).lt(Bill::getPaidAt, d.plusDays(1).atStartOfDay())
                .eq(status != null && !status.isBlank(), Bill::getStatus, status).eq(dispense != null && !dispense.isBlank(), Bill::getDispenseStatus, dispense);
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            List<Long> pids = patients.selectList(new LambdaQueryWrapper<Patient>().like(Patient::getName, k)).stream().map(Patient::getId).toList();
            w.and(x -> { x.eq(Bill::getBillNo, k); if (!pids.isEmpty()) x.or().in(Bill::getPatientId, pids); });
        }
        List<Bill> bs = bills.selectList(w.orderByDesc(Bill::getPaidAt).last("LIMIT 300"));
        List<BillVO> out = vos(bs);
        if (pharmacyId != null) out = out.stream().filter(b -> b.items().stream().anyMatch(i -> pharmacyId.equals(i.pharmacyId()))).toList();
        return out;
    }

    public BillVO bill(Long id, List<StockWarn> warns) {
        Bill b = bills.selectById(id);
        if (b == null) throw new BizException("emg.billNotFound");
        BillVO v = vos(List.of(b)).getFirst();
        return new BillVO(v.id(), v.billNo(), v.patientId(), v.patientName(), v.genderCode(), v.birthDate(), v.patientNo(), v.visitNo(), v.deptId(), v.deptName(),
                v.deptNameEn(), v.doctorName(), v.doctorNameEn(), v.total(), v.payMethod(), v.payRef(), v.status(), v.paidAt(), v.cashierName(), v.refundedAt(),
                v.refundByName(), v.refundReason(), v.dispenseStatus(), v.uploadStatus(), v.uploadedAt(), v.items(), warns);
    }

    public BillVO detail(Long id) { requireEmergency(); return bill(id, List.of()); }

    List<BillVO> vos(List<Bill> bs) {
        if (bs.isEmpty()) return List.of();
        List<Long> ids = bs.stream().map(Bill::getId).toList();
        Map<Long, List<BillItem>> im = items.selectList(new LambdaQueryWrapper<BillItem>().in(BillItem::getBillId, ids).orderByAsc(BillItem::getCreatedAt))
                .stream().collect(Collectors.groupingBy(BillItem::getBillId));
        Map<Long, Patient> pm = patients.selectBatchIds(bs.stream().map(Bill::getPatientId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Patient::getId, Function.identity()));
        Set<Long> vids = bs.stream().map(Bill::getVisitId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Visit> vm = vids.isEmpty() ? Map.of() : visits.selectBatchIds(vids).stream().collect(Collectors.toMap(Visit::getId, Function.identity()));
        Set<Long> mainIds = pm.values().stream().map(Patient::getMainPatientId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, SnapPatient> sp = mainIds.isEmpty() ? Map.of() : sPatients.selectBatchIds(mainIds).stream()
                .collect(Collectors.toMap(SnapPatient::getId, Function.identity()));
        Map<Long, SnapDept> dm = deptMap();
        Map<Long, SnapStaff> sm = staffMap();
        List<BillVO> out = new ArrayList<>();
        for (Bill b : bs) {
            Patient p = pm.get(b.getPatientId());
            SnapPatient s = p == null || p.getMainPatientId() == null ? null : sp.get(p.getMainPatientId());
            SnapDept d = b.getDeptId() == null ? null : dm.get(b.getDeptId());
            SnapStaff doc = b.getDoctorId() == null ? null : sm.get(b.getDoctorId());
            Visit v = b.getVisitId() == null ? null : vm.get(b.getVisitId());
            List<ItemVO> iv = im.getOrDefault(b.getId(), List.of()).stream().map(i -> {
                SnapDept ph = i.getPharmacyId() == null ? null : dm.get(i.getPharmacyId());
                return new ItemVO(i.getId(), i.getKind(), i.getItemCode(), i.getItemName(), i.getItemNameEn(), i.getSpec(), i.getUnit(), i.getPrice(), i.getQty(),
                        i.getAmount(), i.getPharmacyId(), ph == null ? null : ph.getName(), ph == null ? null : ph.getNameEn(),
                        Integer.valueOf(1).equals(i.getDispensed()), i.getDispensedAt(), i.getDispensedByName());
            }).toList();
            out.add(new BillVO(b.getId(), b.getBillNo(), b.getPatientId(), p == null ? null : p.getName(), p == null ? null : p.getGenderCode(),
                    p == null ? null : p.getBirthDate(), s == null ? null : s.getPatientNo(), v == null ? null : v.getVisitNo(), b.getDeptId(),
                    d == null ? null : d.getName(), d == null ? null : d.getNameEn(), doc == null ? null : doc.getName(), doc == null ? null : doc.getNameEn(),
                    b.getTotal(), b.getPayMethod(), b.getPayRef(), b.getStatus(), b.getPaidAt(), b.getCashierName(), b.getRefundedAt(), b.getRefundByName(),
                    b.getRefundReason(), b.getDispenseStatus(), b.getUploadStatus(), b.getUploadedAt(), iv, List.of()));
        }
        return out;
    }

    /** 退费：未发药、未上传的收费单整单退；挂号费退费同时作废挂号。 */
    @Transactional
    public BillVO refund(Long id, String reason) {
        requireEmergency();
        if (reason == null || reason.isBlank()) throw new BizException("emg.reasonRequired");
        if (reason.length() > 200) throw new BizException("emg.tooLong", 200);
        Bill b = bills.selectById(id);
        if (b == null) throw new BizException("emg.billNotFound");
        if (!"PAID".equals(b.getStatus())) throw new BizException("emg.notPaid");
        if (!"LOCAL".equals(b.getUploadStatus())) throw new BizException("emg.alreadyUploaded");
        if (items.selectCount(new LambdaQueryWrapper<BillItem>().eq(BillItem::getBillId, id).eq(BillItem::getDispensed, 1)) > 0)
            throw new BizException("emg.alreadyDispensed");
        SessionUser u = CurrentUser.get();
        b.setStatus("REFUNDED"); b.setRefundedAt(LocalDateTime.now()); b.setRefundByName(u.displayName()); b.setRefundReason(reason.trim());
        if ("PENDING".equals(b.getDispenseStatus())) b.setDispenseStatus("NONE");
        if (bills.updateById(b) == 0) throw new BizException("error.concurrentUpdate");
        if (b.getVisitId() != null && items.selectCount(new LambdaQueryWrapper<BillItem>().eq(BillItem::getBillId, id).eq(BillItem::getKind, "REG")) > 0) {
            Visit v = visits.selectById(b.getVisitId());
            if (v != null) { v.setStatus("CANCELLED"); visits.updateById(v); }
        }
        return bill(id, List.of());
    }

    // ================================================================ 发药

    /** 发出某药房在这张收费单上的全部药品。药房须在本人数据范围内（范围为空 = 全部）。 */
    @Transactional
    public BillVO dispense(Long billId, Long pharmacyId) {
        requireEmergency();
        SessionUser u = CurrentUser.get();
        if (pharmacyId == null || (u.scopeDeptIds() != null && !u.scopeDeptIds().isEmpty() && !u.scopeDeptIds().contains(pharmacyId)))
            throw new BizException("emg.pharmacyScope");
        Bill b = bills.selectById(billId);
        if (b == null) throw new BizException("emg.billNotFound");
        if (!"PAID".equals(b.getStatus())) throw new BizException("emg.notPaid");
        List<BillItem> mine = items.selectList(new LambdaQueryWrapper<BillItem>().eq(BillItem::getBillId, billId).eq(BillItem::getKind, "DRUG")
                .eq(BillItem::getPharmacyId, pharmacyId).eq(BillItem::getDispensed, 0));
        if (mine.isEmpty()) throw new BizException("emg.nothingToDispense");
        List<StockWarn> warns = stockWarnings(mine, billId);
        LocalDateTime now = LocalDateTime.now();
        for (BillItem i : mine) { i.setDispensed(1); i.setDispensedAt(now); i.setDispensedByName(u.displayName()); items.updateById(i); }
        long left = items.selectCount(new LambdaQueryWrapper<BillItem>().eq(BillItem::getBillId, billId).eq(BillItem::getKind, "DRUG").eq(BillItem::getDispensed, 0));
        b.setDispenseStatus(left == 0 ? "DONE" : "PENDING");
        if (bills.updateById(b) == 0) throw new BizException("error.concurrentUpdate");
        return bill(billId, warns);
    }

    // ================================================================ 汇总与上传

    public Summary summary(LocalDate from, LocalDate to) {
        requireEmergency();
        LocalDate f = from == null ? LocalDate.now() : from, t = to == null ? f : to;
        if (t.isBefore(f)) throw new BizException("ops.dateOrder");
        List<Bill> bs = bills.selectList(new LambdaQueryWrapper<Bill>().ge(Bill::getPaidAt, f.atStartOfDay()).lt(Bill::getPaidAt, t.plusDays(1).atStartOfDay()));
        List<ManifestRow> rows = EmgPayload.manifest(bs);
        return new Summary(f, t, rows, rows.stream().mapToInt(ManifestRow::paidCount).sum(),
                rows.stream().map(ManifestRow::paidAmount).reduce(BigDecimal.ZERO, BigDecimal::add), rows.stream().mapToInt(ManifestRow::refundCount).sum(),
                rows.stream().map(ManifestRow::refundAmount).reduce(BigDecimal.ZERO, BigDecimal::add),
                (int) bs.stream().filter(b -> "LOCAL".equals(b.getUploadStatus())).count(), (int) bs.stream().filter(b -> "UPLOADED".equals(b.getUploadStatus())).count(),
                (int) bs.stream().filter(b -> "PAID".equals(b.getStatus()) && "PENDING".equals(b.getDispenseStatus())).count());
    }

    static boolean uploadable(Bill b) {
        return "LOCAL".equals(b.getUploadStatus()) && !("PAID".equals(b.getStatus()) && "PENDING".equals(b.getDispenseStatus()));
    }

    public List<UploadRow> pendingUpload() {
        requireEmergency();
        List<Bill> bs = bills.selectList(new LambdaQueryWrapper<Bill>().eq(Bill::getUploadStatus, "LOCAL").orderByAsc(Bill::getBillNo));
        Map<Long, Patient> pm = bs.isEmpty() ? Map.of() : patients.selectBatchIds(bs.stream().map(Bill::getPatientId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Patient::getId, Function.identity()));
        return bs.stream().map(b -> new UploadRow(b.getId(), b.getBillNo(), pm.containsKey(b.getPatientId()) ? pm.get(b.getPatientId()).getName() : null,
                b.getTotal(), b.getPayMethod(), b.getStatus(), b.getPaidAt(), b.getCashierName(), b.getDispenseStatus(), uploadable(b))).toList();
    }

    public List<Batch> uploadHistory() {
        requireEmergency();
        return batches.selectList(new LambdaQueryWrapper<Batch>().orderByDesc(Batch::getSentAt).last("LIMIT 100"));
    }

    /** 上传选中的收费单（连同患者、挂号）。主系统按单号去重，重复上传不会重复入账。 */
    public UploadOutcome upload(List<Long> billIds) {
        requireEmergency();
        if (billIds == null || billIds.isEmpty()) throw new BizException("emg.selectBills");
        if (billIds.size() > 500) throw new BizException("emg.tooManyBills");
        List<Bill> sel = bills.selectBatchIds(billIds);
        if (sel.size() != new HashSet<>(billIds).size()) throw new BizException("emg.billNotFound");
        for (Bill b : sel) if (!uploadable(b)) throw new BizException("emg.notUploadable", b.getBillNo());
        sel.sort(Comparator.comparing(Bill::getBillNo));
        SessionUser u = CurrentUser.get();
        List<Bill> all = bills.selectList(null);
        String min = all.stream().map(Bill::getBillNo).min(String::compareTo).orElse(null), max = all.stream().map(Bill::getBillNo).max(String::compareTo).orElse(null);
        Map<Long, List<BillItem>> im = items.selectList(new LambdaQueryWrapper<BillItem>().in(BillItem::getBillId, sel.stream().map(Bill::getId).toList()))
                .stream().collect(Collectors.groupingBy(BillItem::getBillId));
        Set<Long> vids = sel.stream().map(Bill::getVisitId).filter(Objects::nonNull).collect(Collectors.toSet());
        List<Visit> vs = vids.isEmpty() ? List.of() : visits.selectBatchIds(vids);
        Set<Long> pids = new HashSet<>();
        sel.forEach(b -> pids.add(b.getPatientId()));
        vs.forEach(v -> pids.add(v.getPatientId()));
        List<UPatient> ups = patients.selectBatchIds(pids).stream().map(p -> new UPatient(p.getId(), p.getMainPatientId(), p.getName(), p.getGenderCode(),
                p.getBirthDate(), p.getIdNoEnc(), p.getIdNoHash(), p.getPhoneEnc(), p.getPhoneHash())).toList();
        List<UVisit> uvs = vs.stream().map(v -> new UVisit(v.getId(), v.getVisitNo(), v.getPatientId(), v.getDeptId(), v.getDoctorId(), v.getScheduleId(),
                v.getClinicType(), v.getVisitAt(), v.getOperatorId(), v.getOperatorName(), v.getStatus())).toList();
        List<UBill> ubs = new ArrayList<>();
        for (Bill b : sel) {
            List<UItem> ui = im.getOrDefault(b.getId(), List.of()).stream().map(i -> new UItem(i.getId(), i.getKind(), i.getItemCode(), i.getItemName(),
                    i.getItemNameEn(), i.getSpec(), i.getUnit(), i.getFeeCategory(), i.getPrice(), i.getQty(), i.getAmount(), i.getPharmacyId(), i.getDispensed(),
                    i.getDispensedAt(), i.getDispensedByName())).toList();
            String sum = EmgPayload.checksum(b.getBillNo(), b.getTotal(), b.getPayMethod(), b.getStatus(), b.getPaidAt(), b.getRefundedAt(), ui);
            ubs.add(new UBill(b.getId(), b.getBillNo(), b.getPatientId(), b.getVisitId(), b.getDeptId(), b.getDoctorId(), b.getTotal(), b.getPayMethod(),
                    b.getPayRef(), b.getStatus(), b.getPaidAt(), b.getCashierId(), b.getCashierName(), b.getRefundedAt(), b.getRefundByName(),
                    b.getRefundReason(), b.getDispenseStatus(), sum, ui));
        }
        String batchNo = EmgPayload.no(EmgPayload.BATCH_PREFIX, code(), seq.next("EMG_BATCH"));
        LocalDateTime now = LocalDateTime.now();
        Upload up = new Upload(code(), batchNo, now, u.displayName(), all.size(), min, max, EmgPayload.manifest(all), ups, uvs, ubs);
        UploadResult r = sync.send(up);
        Set<String> conflicted = r.conflicts().stream().map(c -> c.contains(":") ? c.substring(0, c.indexOf(':')) : c).collect(Collectors.toSet());
        return tx.execute(st -> markUploaded(sel, conflicted, batchNo, now, u.displayName(), r));
    }

    UploadOutcome markUploaded(List<Bill> sel, Set<String> conflicted, String batchNo, LocalDateTime now, String uploader, UploadResult r) {
        Batch b = new Batch();
        b.setServerCode(code()); b.setBatchNo(batchNo); b.setStatus("SENT"); b.setSentAt(now); b.setUploaderName(uploader);
        int n = 0;
        BigDecimal paid = BigDecimal.ZERO, refunded = BigDecimal.ZERO;
        for (Bill x : sel) {
            if (conflicted.contains(x.getBillNo())) continue;
            n++;
            if ("REFUNDED".equals(x.getStatus())) refunded = refunded.add(x.getTotal()); else paid = paid.add(x.getTotal());
        }
        b.setBillCount(n); b.setPaidAmount(paid); b.setRefundAmount(refunded);
        b.setMessage(r.conflicts().isEmpty() ? null : String.join(",", r.conflicts()));
        if (b.getMessage() != null && b.getMessage().length() > 500) b.setMessage(b.getMessage().substring(0, 500));
        batches.insert(b);
        for (Bill x : sel) {
            if (conflicted.contains(x.getBillNo())) continue;
            Bill fresh = bills.selectById(x.getId());
            fresh.setUploadStatus("UPLOADED"); fresh.setUploadedAt(now); fresh.setBatchId(b.getId());
            bills.updateById(fresh);
        }
        return new UploadOutcome(batchNo, r.accepted(), r.duplicates(), r.conflicts(), n);
    }
}
