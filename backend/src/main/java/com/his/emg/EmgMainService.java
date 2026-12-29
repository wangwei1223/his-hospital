package com.his.emg;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.CatalogServices.ChargeItemService;
import com.his.catalog.CatalogServices.DrugService;
import com.his.catalog.ChargeItem;
import com.his.catalog.Drug;
import com.his.catalog.Price;
import com.his.catalog.PriceService;
import com.his.common.exception.BizException;
import com.his.dict.DictItem;
import com.his.dict.DictService;
import com.his.emg.EmgEntities.*;
import com.his.emg.EmgPayload.*;
import com.his.opd.ScheduleService;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.StaffService;
import com.his.patient.PatientService;
import com.his.pharmacy.StockService;
import com.his.system.service.EmergencyAccountService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/** 主系统侧：给应急服务器下发快照（EMG-01），接收应急服务器上传的数据（EMG-03）。 */
@Service
public class EmgMainService {
    private static final Logger log = LoggerFactory.getLogger(EmgMainService.class);
    static final Map<String, String> DRUG_FEE = Map.of("WESTERN", "WESTERN", "PATENT", "PATENT", "HERB_PIECE", "HERB", "HERB_GRANULE", "HERB");

    private final EmgProps props;
    private final DeptService depts;
    private final StaffService staff;
    private final DictService dict;
    private final ChargeItemService chargeItems;
    private final DrugService drugs;
    private final PriceService prices;
    private final StockService stock;
    private final PatientService patients;
    private final ScheduleService schedules;
    private final EmergencyAccountService accounts;
    private final SyncLogMapper syncLogs;
    private final PatientMapper ePatients;
    private final VisitMapper eVisits;
    private final BillMapper eBills;
    private final BillItemMapper eItems;
    private final BatchMapper batches;
    private final ManifestMapper manifests;
    private final com.his.common.crypto.SmCrypto crypto;
    private final com.his.org.InstitutionService institution;
    private com.his.audit.AuditService audit;

    @org.springframework.beans.factory.annotation.Autowired
    void setAudit(com.his.audit.AuditService audit) { this.audit = audit; }

    public EmgMainService(EmgProps props, DeptService depts, StaffService staff, DictService dict, ChargeItemService chargeItems, DrugService drugs,
                          PriceService prices, StockService stock, PatientService patients, ScheduleService schedules, EmergencyAccountService accounts,
                          SyncLogMapper syncLogs, PatientMapper ePatients, VisitMapper eVisits, BillMapper eBills, BillItemMapper eItems,
                          BatchMapper batches, ManifestMapper manifests, com.his.common.crypto.SmCrypto crypto,
                          com.his.org.InstitutionService institution) {
        this.props = props; this.depts = depts; this.staff = staff; this.dict = dict; this.chargeItems = chargeItems; this.drugs = drugs; this.prices = prices;
        this.stock = stock; this.patients = patients; this.schedules = schedules; this.accounts = accounts; this.syncLogs = syncLogs;
        this.ePatients = ePatients; this.eVisits = eVisits; this.eBills = eBills; this.eItems = eItems; this.batches = batches; this.manifests = manifests;
        this.crypto = crypto; this.institution = institution;
    }

    static boolean validCode(String c) { return c != null && c.matches("[A-Z0-9]{1,8}"); }

    void requireKey(String key, String serverCode, String clientIp, String kind) {
        if (props.emergency()) throw new BizException(HttpStatus.NOT_FOUND, "error.noRoute");
        if (!EmgPayload.keyOk(props, key)) {
            log(kind, serverCode, false, null, null, "bad key", clientIp);
            throw new BizException(HttpStatus.FORBIDDEN, "emg.badKey");
        }
        if (!validCode(serverCode)) throw new BizException("emg.badServerCode");
    }

    private boolean sameKey(String enc, String hash) {
        if (enc == null || enc.isEmpty()) return true;
        try { return hash != null && hash.equals(crypto.hash(crypto.decrypt(enc))); } catch (RuntimeException e) { return false; }
    }

    void log(String kind, String serverCode, boolean ok, LocalDateTime generatedAt, String counts, String message, String clientIp) {
        SyncLog l = new SyncLog();
        l.setKind(kind); l.setServerCode(serverCode != null && serverCode.length() > 8 ? serverCode.substring(0, 8) : serverCode); l.setOk(ok ? 1 : 0);
        l.setGeneratedAt(generatedAt); l.setCounts(counts); l.setMessage(message == null ? null : message.length() > 500 ? message.substring(0, 500) : message);
        l.setClientIp(clientIp);
        syncLogs.insert(l);
    }

    // ================================================================ 快照

    public Snapshot snapshot(String key, String serverCode, String clientIp) {
        requireKey(key, serverCode, clientIp, "SNAPSHOT_SERVED");
        Snapshot s = build(serverCode);
        log("SNAPSHOT_SERVED", serverCode, true, s.generatedAt(), s.counts(), null, clientIp);
        return s;
    }

    Snapshot build(String serverCode) {
        LocalDateTime now = LocalDateTime.now();
        List<SnapDept> ds = new ArrayList<>();
        for (Dept d : depts.list(null, true)) {
            SnapDept x = new SnapDept();
            x.setId(d.getId()); x.setCode(d.getCode()); x.setName(d.getName()); x.setNameEn(d.getNameEn()); x.setUnitType(d.getUnitType()); x.setParentId(d.getParentId());
            ds.add(x);
        }
        List<SnapStaff> ss = new ArrayList<>();
        for (StaffService.StaffVO v : staff.listAll(null, null, null, 1)) {
            SnapStaff x = new SnapStaff();
            x.setId(v.id()); x.setCode(v.code()); x.setName(v.name()); x.setNameEn(v.nameEn()); x.setDeptId(v.deptId()); x.setStaffType(v.staffType()); x.setTitleCode(v.titleCode());
            ss.add(x);
        }
        List<SnapDict> dicts = new ArrayList<>();
        for (String t : EmgPayload.SYNC_DICTS)
            for (DictItem i : dict.items(t, true)) {
                SnapDict x = new SnapDict();
                x.setId(i.getId()); x.setTypeCode(t); x.setItemCode(i.getItemCode()); x.setName(i.getName()); x.setNameEn(i.getNameEn()); x.setSortNo(i.getSortNo());
                dicts.add(x);
            }
        List<SnapItem> items = new ArrayList<>();
        List<ChargeItem> cis = chargeItems.activeAll();
        Map<String, Price> cp = prices.pricesAt("CHARGE", cis.stream().map(ChargeItem::getCode).toList(), now);
        for (ChargeItem c : cis) {
            Price p = cp.get(c.getCode());
            if (p == null || p.getUnitPrice() == null) continue;
            SnapItem x = new SnapItem();
            x.setItemType("CHARGE"); x.setCode(c.getCode()); x.setName(c.getName()); x.setNameEn(c.getNameEn()); x.setPinyin(c.getPinyin()); x.setUnit(c.getUnit());
            x.setFeeCategory(c.getFeeCategory()); x.setQtyDecimals(c.getQtyDecimals()); x.setPrice(p.getUnitPrice());
            items.add(x);
        }
        List<Drug> dl = drugs.activeAll();
        Map<String, Price> dp = prices.pricesAt("DRUG", dl.stream().map(Drug::getCode).toList(), now);
        for (Drug d : dl) {
            Price p = dp.get(d.getCode());
            if (p == null || p.getUnitPrice() == null) continue;
            SnapItem x = new SnapItem();
            x.setItemType("DRUG"); x.setCode(d.getCode()); x.setName(d.getName()); x.setNameEn(d.getNameEn()); x.setPinyin(d.getPinyin()); x.setSpec(d.getSpec());
            x.setUnit(d.getUnit()); x.setDrugCategory(d.getDrugCategory()); x.setFeeCategory(DRUG_FEE.getOrDefault(d.getDrugCategory(), "WESTERN"));
            x.setQtyDecimals(d.getQtyDecimals()); x.setPrice(p.getUnitPrice());
            items.add(x);
        }
        // 可用库存要扣掉已回传、尚未入账的应急发药
        Map<String, BigDecimal> pending = pendingDrugQty(null);
        List<SnapStock> st = new ArrayList<>();
        for (StockService.AvailRow r : stock.availableAll()) {
            SnapStock x = new SnapStock();
            x.setPharmacyId(r.pharmacyId()); x.setDrugCode(r.drugCode());
            x.setQty(r.qty().subtract(pending.getOrDefault(r.pharmacyId() + "|" + r.drugCode(), BigDecimal.ZERO)).max(BigDecimal.ZERO));
            st.add(x);
        }
        List<SnapPatient> ps = new ArrayList<>();
        for (PatientService.IndexRow r : patients.syncIndex()) {
            SnapPatient x = new SnapPatient();
            x.setId(r.id()); x.setPatientNo(r.patientNo()); x.setName(r.name()); x.setPinyin(r.pinyin()); x.setGenderCode(r.genderCode()); x.setBirthDate(r.birthDate());
            x.setIdNoHash(r.idNoHash()); x.setPhoneHash(r.phoneHash()); x.setIdNoMasked(r.idNoMasked()); x.setPhoneMasked(r.phoneMasked());
            x.setInsuranceNo(r.insuranceNo()); x.setAllergy(r.allergy() ? 1 : 0); x.setTemporary(r.temporary() ? 1 : 0);
            ps.add(x);
        }
        List<SnapSchedule> sch = new ArrayList<>();
        LocalDate today = now.toLocalDate();
        for (ScheduleService.ScheduleVO v : schedules.list(today, today.plusDays(props.days() - 1), null, null)) {
            SnapSchedule x = new SnapSchedule();
            x.setId(v.id()); x.setDeptId(v.deptId()); x.setDoctorId(v.doctorId()); x.setWorkDate(v.workDate()); x.setPeriod(v.period());
            x.setStartTime(v.startTime() == null ? null : v.startTime().toString()); x.setEndTime(v.endTime() == null ? null : v.endTime().toString());
            x.setClinicType(v.clinicType()); x.setChargeItemCode(v.chargeItemCode()); x.setFee(v.fee()); x.setCapacity(v.capacity()); x.setUsed(v.used());
            x.setStatus(v.status());
            sch.add(x);
        }
        return new Snapshot(serverCode, now, ds, ss, dicts, items, st, ps, sch, accounts.export(EmgSync.PERM_PREFIX), institution.get());
    }

    /** 已回传、尚未入账的应急发药数量（药房|药品 → 数量）；batchId 为 null 时全部批次。 */
    Map<String, BigDecimal> pendingDrugQty(Long batchId) {
        List<Bill> bs = eBills.selectList(new LambdaQueryWrapper<Bill>().eq(Bill::getPostStatus, "PENDING").eq(Bill::getStatus, "PAID")
                .eq(batchId != null, Bill::getBatchId, batchId));
        Map<String, BigDecimal> m = new HashMap<>();
        if (bs.isEmpty()) return m;
        for (BillItem i : eItems.selectList(new LambdaQueryWrapper<BillItem>().in(BillItem::getBillId, bs.stream().map(Bill::getId).toList())
                .eq(BillItem::getKind, "DRUG")))
            m.merge(i.getPharmacyId() + "|" + i.getItemCode(), i.getQty(), BigDecimal::add);
        return m;
    }

    // ================================================================ 接收上传

    @Transactional
    public UploadResult receive(String key, Upload u, String clientIp) {
        requireKey(key, u == null ? null : u.serverCode(), clientIp, "UPLOAD_RECEIVED");
        String code = u.serverCode();
        if (u.batchNo() == null || u.batchNo().isBlank() || u.batchNo().length() > 40 || u.bills() == null || u.bills().isEmpty())
            throw new BizException("emg.badUpload");
        Batch existing = batches.selectOne(new LambdaQueryWrapper<Batch>().eq(Batch::getServerCode, code).eq(Batch::getBatchNo, u.batchNo()));
        if (existing != null) {   // 重复发送同一批次：幂等
            log("UPLOAD_RECEIVED", code, true, null, "bills=" + u.bills().size(), "duplicate batch " + u.batchNo(), clientIp);
            return new UploadResult(u.batchNo(), 0, u.bills().size(), List.of());
        }
        for (UPatient p : u.patients() == null ? List.<UPatient>of() : u.patients())   // 两端加密密钥必须一致，否则身份证号、手机号无法核对
            if (!sameKey(p.idNoEnc(), p.idNoHash()) || !sameKey(p.phoneEnc(), p.phoneHash())) {
                log("UPLOAD_RECEIVED", code, false, null, "bills=" + u.bills().size(), "crypto key mismatch", clientIp);
                throw new BizException("emg.cryptoMismatch");
            }
        Batch b = new Batch();
        b.setServerCode(code); b.setBatchNo(u.batchNo()); b.setIssuedCount(u.issuedCount()); b.setBillMin(u.billMin()); b.setBillMax(u.billMax());
        b.setSentAt(u.sentAt()); b.setUploaderName(u.uploaderName()); b.setReceivedAt(LocalDateTime.now()); b.setStatus("RECEIVED");
        b.setBillCount(0); b.setPaidAmount(BigDecimal.ZERO); b.setRefundAmount(BigDecimal.ZERO);
        batches.insert(b);
        Map<Long, Long> pid = new HashMap<>(), vid = new HashMap<>();
        for (UPatient p : u.patients() == null ? List.<UPatient>of() : u.patients()) {
            Patient x = ePatients.selectOne(new LambdaQueryWrapper<Patient>().eq(Patient::getServerCode, code).eq(Patient::getSrcId, p.id()));
            if (x == null) {
                x = new Patient();
                x.setServerCode(code); x.setSrcId(p.id()); x.setBatchId(b.getId());
                fillPatient(x, p);
                ePatients.insert(x);
            } else if (x.getResolveAction() == null) {
                fillPatient(x, p);
                ePatients.updateById(x);
            }
            pid.put(p.id(), x.getId());
        }
        for (UVisit v : u.visits() == null ? List.<UVisit>of() : u.visits()) {
            Visit x = eVisits.selectOne(new LambdaQueryWrapper<Visit>().eq(Visit::getServerCode, code).eq(Visit::getVisitNo, v.visitNo()));
            if (x == null) {
                x = new Visit();
                x.setServerCode(code); x.setSrcId(v.id()); x.setBatchId(b.getId()); x.setVisitNo(v.visitNo()); x.setPatientId(pid.get(v.patientId()));
                x.setDeptId(v.deptId()); x.setDoctorId(v.doctorId()); x.setScheduleId(v.scheduleId()); x.setClinicType(v.clinicType()); x.setVisitAt(v.visitAt());
                x.setOperatorId(v.operatorId()); x.setOperatorName(v.operatorName()); x.setStatus(v.status());
                if (x.getPatientId() == null) throw new BizException("emg.badUpload");
                eVisits.insert(x);
            } else if (!Objects.equals(x.getStatus(), v.status())) { x.setStatus(v.status()); eVisits.updateById(x); }
            vid.put(v.id(), x.getId());
        }
        int accepted = 0, dup = 0;
        BigDecimal paid = BigDecimal.ZERO, refunded = BigDecimal.ZERO;
        List<String> conflicts = new ArrayList<>();
        for (UBill ub : u.bills()) {
            String sum = EmgPayload.checksum(ub.billNo(), ub.total(), ub.payMethod(), ub.status(), ub.paidAt(), ub.refundedAt(), ub.items());
            if (!sum.equals(ub.checksum())) { conflicts.add(ub.billNo() + ":checksum"); continue; }
            Bill x = eBills.selectOne(new LambdaQueryWrapper<Bill>().eq(Bill::getServerCode, code).eq(Bill::getBillNo, ub.billNo()));
            if (x != null) {
                if (sum.equals(x.getChecksum())) dup++; else conflicts.add(ub.billNo() + ":changed");
                continue;
            }
            Long patientId = pid.get(ub.patientId());
            if (patientId == null) { conflicts.add(ub.billNo() + ":patient"); continue; }
            x = new Bill();
            x.setServerCode(code); x.setSrcId(ub.id()); x.setBatchId(b.getId()); x.setBillNo(ub.billNo()); x.setPatientId(patientId);
            x.setVisitId(ub.visitId() == null ? null : vid.get(ub.visitId())); x.setDeptId(ub.deptId()); x.setDoctorId(ub.doctorId()); x.setTotal(ub.total());
            x.setPayMethod(ub.payMethod()); x.setPayRef(ub.payRef()); x.setStatus(ub.status()); x.setPaidAt(ub.paidAt()); x.setCashierId(ub.cashierId());
            x.setCashierName(ub.cashierName()); x.setRefundedAt(ub.refundedAt()); x.setRefundByName(ub.refundByName()); x.setRefundReason(ub.refundReason());
            x.setDispenseStatus(ub.dispenseStatus()); x.setUploadStatus("RECEIVED"); x.setUploadedAt(LocalDateTime.now()); x.setPostStatus("PENDING");
            x.setChecksum(sum);
            eBills.insert(x);
            for (UItem i : ub.items()) {
                BillItem y = new BillItem();
                y.setSrcId(i.id()); y.setBillId(x.getId()); y.setKind(i.kind()); y.setItemCode(i.itemCode()); y.setItemName(i.itemName()); y.setItemNameEn(i.itemNameEn());
                y.setSpec(i.spec()); y.setUnit(i.unit()); y.setFeeCategory(i.feeCategory()); y.setPrice(i.price()); y.setQty(i.qty()); y.setAmount(i.amount());
                y.setPharmacyId(i.pharmacyId()); y.setDispensed(i.dispensed() == null ? 0 : i.dispensed()); y.setDispensedAt(i.dispensedAt());
                y.setDispensedByName(i.dispensedByName());
                eItems.insert(y);
            }
            accepted++;
            if ("REFUNDED".equals(ub.status())) refunded = refunded.add(ub.total()); else paid = paid.add(ub.total());
        }
        for (ManifestRow r : u.manifest() == null ? List.<ManifestRow>of() : u.manifest()) {
            Manifest m = new Manifest();
            m.setBatchId(b.getId()); m.setCashierId(r.cashierId()); m.setCashierName(r.cashierName()); m.setPayMethod(r.payMethod());
            m.setPaidCount(r.paidCount()); m.setPaidAmount(r.paidAmount()); m.setRefundCount(r.refundCount()); m.setRefundAmount(r.refundAmount());
            manifests.insert(m);
        }
        b = batches.selectById(b.getId());   // 先读后改（刚插入的对象没有 version）
        b.setBillCount(accepted); b.setPaidAmount(paid); b.setRefundAmount(refunded);
        b.setStatus(accepted == 0 ? "POSTED" : "RECEIVED");
        b.setMessage(conflicts.isEmpty() ? null : String.join(",", conflicts));
        if (b.getMessage() != null && b.getMessage().length() > 500) b.setMessage(b.getMessage().substring(0, 500));
        batches.updateById(b);
        log("UPLOAD_RECEIVED", code, conflicts.isEmpty(), null, "accepted=" + accepted + ",duplicates=" + dup + ",conflicts=" + conflicts.size(),
                b.getMessage(), clientIp);
        // 免登录接口（同步密钥鉴权）不走 @Audited（会把密钥当目标 ID），这里单独记审计
        audit.record(null, "emg:" + code, null, "EMG_UPLOAD_RECEIVED", "EMG", "EMG_BATCH", String.valueOf(b.getId()),
                "batch=" + u.batchNo() + ",accepted=" + accepted + ",duplicates=" + dup + ",conflicts=" + conflicts.size(), true, null);
        return new UploadResult(u.batchNo(), accepted, dup, conflicts);
    }

    private static void fillPatient(Patient x, UPatient p) {
        x.setMainPatientId(p.mainPatientId()); x.setName(p.name()); x.setGenderCode(p.genderCode()); x.setBirthDate(p.birthDate());
        x.setIdNoEnc(p.idNoEnc()); x.setIdNoHash(p.idNoHash()); x.setPhoneEnc(p.phoneEnc()); x.setPhoneHash(p.phoneHash());
    }
}
