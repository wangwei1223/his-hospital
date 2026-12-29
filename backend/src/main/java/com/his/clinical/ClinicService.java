package com.his.clinical;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.billing.Charge;
import com.his.billing.ChargeService;
import com.his.billing.SettlementService;
import com.his.catalog.CatalogServices;
import com.his.catalog.ClinicalItem;
import com.his.catalog.ClinicalItemCharge;
import com.his.catalog.Diagnosis;
import com.his.catalog.Drug;
import com.his.catalog.Frequency;
import com.his.catalog.ItemChargeService;
import com.his.clinical.ClinicalEntities.*;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.emr.EmrService;
import com.his.opd.DoctorVisitService;
import com.his.opd.DoctorVisitService.VisitContext;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.Staff;
import com.his.org.StaffService;
import com.his.patient.Allergy;
import com.his.patient.Patient;
import com.his.patient.PatientDtos;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.system.service.ParamService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Period;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 门诊医生站（OPD-05~10）：诊断、西药/中成药处方、中药处方、检查检验与治疗处置申请、诊结、历次就诊。
 * <p>
 * 处方先存草稿，签发时按基础用药规则校验（{@link DrugRules}）：拦截类须填理由、提醒类须确认，理由随处方保存供药师审方。
 * 签发、申请时生成未缴费的费用明细（billing 模块），作废时一并作废（已缴费的须先退费）。
 * 本模块不读写门诊、患者、字典、收费的表，只调用它们的 Service。
 */
@Service
public class ClinicService {
    private static final Set<String> WESTERN_CATEGORIES = Set.of("WESTERN", "PATENT");
    private static final Set<String> HERB_FORMS = Set.of("HERB_PIECE", "HERB_GRANULE");
    private static final Set<String> RX_TYPES = Set.of("NORMAL", "EMERGENCY", "PEDIATRIC");

    private final ClinicalEntities.DiagnosisMapper diagnoses;
    private final ClinicalEntities.PrescriptionMapper rxs;
    private final ClinicalEntities.PrescriptionItemMapper rxItems;
    private final ClinicalEntities.RequestMapper requests;
    private final ClinicalEntities.RequestItemMapper requestItems;
    private final ClinicalEntities.InteractionMapper interactions;
    private final DoctorVisitService visits;
    private final PatientService patients;
    private final CatalogServices.DrugService drugs;
    private final CatalogServices.DiagnosisService diagCatalog;
    private final CatalogServices.ClinicalItemService items;
    private final CatalogServices.FrequencyService frequencies;
    private final ItemChargeService itemCharges;
    private final ChargeService charges;
    private final StaffService staff;
    private final DeptService depts;
    private final ParamService params;
    private final SeqService seq;
    private final EmrService emr;
    private final JsonMapper json;
    private final ObjectProvider<RxPharmacyHook> pharmacy;
    private final ObjectProvider<RequestExamHook> exam;

    public ClinicService(ClinicalEntities.DiagnosisMapper diagnoses, ClinicalEntities.PrescriptionMapper rxs,
                         ClinicalEntities.PrescriptionItemMapper rxItems, ClinicalEntities.RequestMapper requests,
                         ClinicalEntities.RequestItemMapper requestItems, ClinicalEntities.InteractionMapper interactions,
                         DoctorVisitService visits, PatientService patients, CatalogServices.DrugService drugs,
                         CatalogServices.DiagnosisService diagCatalog, CatalogServices.ClinicalItemService items,
                         CatalogServices.FrequencyService frequencies, ItemChargeService itemCharges, ChargeService charges,
                         StaffService staff, DeptService depts, ParamService params, SeqService seq, EmrService emr, JsonMapper json,
                         ObjectProvider<RxPharmacyHook> pharmacy, ObjectProvider<RequestExamHook> exam) {
        this.pharmacy = pharmacy;
        this.exam = exam;
        this.diagnoses = diagnoses; this.rxs = rxs; this.rxItems = rxItems; this.requests = requests; this.requestItems = requestItems;
        this.interactions = interactions; this.visits = visits; this.patients = patients; this.drugs = drugs; this.diagCatalog = diagCatalog;
        this.items = items; this.frequencies = frequencies; this.itemCharges = itemCharges; this.charges = charges; this.staff = staff;
        this.depts = depts; this.params = params; this.seq = seq; this.emr = emr; this.json = json;
    }

    // ------------------------------------------------------------------ 数据结构

    public record DiagnosisForm(String code, Boolean main, Boolean suspected) {}
    public record DiagnosisVO(Long id, String code, String name, String nameEn, boolean main, boolean suspected) {}

    public record RxItemForm(String drugCode, BigDecimal dose, String route, String frequency, Integer days, BigDecimal qty,
                             Integer groupNo, String decoctMethod, String remark) {}
    public record RxForm(String rxKind, String rxType, BigDecimal weightKg, String herbForm, Integer herbDoses, String decoction,
                         String herbFrequency, String herbUsage, List<RxItemForm> items) {}
    public record RxItemVO(Long id, Integer sortNo, Integer groupNo, String drugCode, String drugName, String drugNameEn, String spec,
                           BigDecimal dose, String doseUnit, String route, String frequency, Integer days, BigDecimal qty, String unit,
                           String packUnit, BigDecimal packQty, BigDecimal unitPrice, BigDecimal amount, boolean skinTest,
                           String decoctMethod, String remark, String abxLevel) {}
    /** 签发时记录的提示与医生理由。 */
    public record AlertRecord(String key, String type, String level, String drugCode, String drugName, Map<String, Object> args,
                              String reason) {}
    public record RxVO(Long id, String rxNo, String rxKind, String rxType, String status, String diagnosisText, BigDecimal weightKg,
                       String herbForm, Integer herbDoses, String decoction, String herbFrequency, String herbUsage,
                       BigDecimal totalAmount, String payStatus, Long doctorId, String doctorName, LocalDateTime createdAt,
                       LocalDateTime submittedAt, String cancelReason, List<AlertRecord> alerts, List<RxItemVO> items,
                       RxPharmacyHook.PharmStatus pharmacy) {}
    public record SubmitForm(Map<String, String> reasons, Boolean confirmed) {}
    public record SubmitResult(boolean ok, List<DrugRules.Alert> alerts, RxVO rx) {}
    public record CheckResult(List<DrugRules.Alert> alerts, List<RxItemVO> items, BigDecimal total) {}

    public record RequestItemForm(String itemCode, BigDecimal qty) {}
    public record RequestForm(List<RequestItemForm> items, String clinicalNote, Long execDeptId) {}
    public record RequestItemVO(String itemCode, String itemName, String itemNameEn, BigDecimal qty, String unit, BigDecimal amount) {}
    public record RequestVO(Long id, String reqNo, String requestType, Long execDeptId, String execDeptName, String execDeptNameEn,
                            String specimen, String clinicalNote, String diagnosisText, String status, BigDecimal totalAmount,
                            String payStatus, Long doctorId, String doctorName, LocalDateTime submittedAt, String cancelReason,
                            List<RequestItemVO> items, RequestExamHook.ExamStatus exam) {}

    public record DoctorInfo(Long staffId, String name, String nameEn, String titleCode, Long deptId, String abxLevel) {}
    public record RxDefaults(String rxType, Double ageYears, boolean pediatric, int normalMaxDays, int emergencyMaxDays, boolean wholePack) {}
    public record Workspace(VisitContext visit, PatientDtos.PatientVO patient, List<Allergy> allergies, List<DiagnosisVO> diagnoses,
                            List<RxVO> prescriptions, List<RequestVO> requests, String emrStatus, DoctorInfo doctor, RxDefaults defaults) {}
    public record HistoryVisit(DoctorVisitService.HistoryRow visit, List<DiagnosisVO> diagnoses, List<RxVO> prescriptions,
                               List<RequestVO> requests, String emrStatus) {}
    public record FinishResult(VisitContext visit, String emrStatus) {}

    // ------------------------------------------------------------------ 工作台

    public Workspace workspace(Long visitId) {
        VisitContext v = visits.requireViewable(visitId);
        Patient p = patients.get(v.patientId());
        Double age = ageYears(p.getBirthDate());
        int pedAge = params.getInt("rx.pediatricAge", 14);
        String rxType = "EMERGENCY".equals(v.clinicType()) ? "EMERGENCY" : (age != null && age < pedAge ? "PEDIATRIC" : "NORMAL");
        return new Workspace(v, patients.toVO(p), patients.allergiesOf(p.getId()), diagnosisList(visitId),
                rxList(rxs.selectList(new LambdaQueryWrapper<Prescription>().eq(Prescription::getVisitId, visitId)
                        .orderByAsc(Prescription::getCreatedAt))),
                requestList(requests.selectList(new LambdaQueryWrapper<Request>().eq(Request::getVisitId, visitId)
                        .orderByAsc(Request::getCreatedAt))),
                emr.statusByVisit(List.of(visitId)).get(visitId), doctorInfo(),
                new RxDefaults(rxType, age, age != null && age < pedAge, params.getInt("rx.normalMaxDays", 7),
                        params.getInt("rx.emergencyMaxDays", 3), params.getBool("rx.wholePack", true)));
    }

    public DoctorInfo doctorInfo() {
        Staff me = me();
        return new DoctorInfo(me.getId(), me.getName(), me.getNameEn(), me.getTitleCode(), me.getDeptId(), abxLevel(me));
    }

    /** 医生的抗菌药物处方权：个人设置优先，否则按职称（参数 rx.abxLevelByTitle）。 */
    public String abxLevel(Staff s) {
        if (s.getAbxLevel() != null) return s.getAbxLevel();
        for (String pair : params.get("rx.abxLevelByTitle", "").split(",")) {
            String[] kv = pair.trim().split(":");
            if (kv.length == 2 && kv[0].trim().equals(s.getTitleCode())) return kv[1].trim();
        }
        return "NONE";
    }

    // ------------------------------------------------------------------ 诊断（OPD-06）

    @Transactional
    public List<DiagnosisVO> saveDiagnoses(Long visitId, List<DiagnosisForm> forms) {
        VisitContext v = visits.requireInProgress(visitId);
        List<DiagnosisForm> list = forms == null ? List.of() : forms.stream().filter(f -> f.code() != null && !f.code().isBlank()).toList();
        Map<String, Diagnosis> cat = diagCatalog.mapByCodes(list.stream().map(DiagnosisForm::code).toList());
        long mains = list.stream().filter(f -> Boolean.TRUE.equals(f.main())).count();
        if (mains > 1) throw new BizException("clinic.oneMainDiagnosis");
        if (list.stream().map(DiagnosisForm::code).distinct().count() < list.size()) throw new BizException("clinic.duplicateDiagnosis");
        diagnoses.delete(new LambdaQueryWrapper<VisitDiagnosis>().eq(VisitDiagnosis::getVisitId, visitId));
        int i = 0;
        for (DiagnosisForm f : list) {
            Diagnosis d = cat.get(f.code());
            if (d == null || !Integer.valueOf(1).equals(d.getStatus())) throw new BizException("catalog.codeNotFound", f.code());
            VisitDiagnosis x = new VisitDiagnosis();
            x.setVisitType(ClinicalEntities.OPD);
            x.setVisitId(visitId);
            x.setPatientId(v.patientId());
            x.setDiagCode(d.getCode());
            x.setDiagName(d.getName());
            x.setDiagNameEn(d.getNameEn());
            x.setIsMain(Boolean.TRUE.equals(f.main()) || (mains == 0 && i == 0) ? 1 : 0);
            x.setSuspected(Boolean.TRUE.equals(f.suspected()) ? 1 : 0);
            x.setSortNo(i++);
            x.setDoctorId(me().getId());
            diagnoses.insert(x);
        }
        return diagnosisList(visitId);
    }

    private List<DiagnosisVO> diagnosisList(Long visitId) {
        return diagnoses.selectList(new LambdaQueryWrapper<VisitDiagnosis>().eq(VisitDiagnosis::getVisitId, visitId)
                        .orderByDesc(VisitDiagnosis::getIsMain).orderByAsc(VisitDiagnosis::getSortNo))
                .stream().map(d -> new DiagnosisVO(d.getId(), d.getDiagCode(), d.getDiagName(), d.getDiagNameEn(),
                        Integer.valueOf(1).equals(d.getIsMain()), Integer.valueOf(1).equals(d.getSuspected()))).toList();
    }

    /** 处方、申请单上的诊断文字：主诊断在前，疑似加"？"。没有主诊断不能开立。 */
    private String diagnosisText(Long visitId) {
        List<DiagnosisVO> list = diagnosisList(visitId);
        if (list.stream().noneMatch(DiagnosisVO::main)) throw new BizException("clinic.mainDiagnosisRequired");
        String s = list.stream().map(d -> d.name() + (d.suspected() ? "？" : "")).collect(Collectors.joining("；"));
        return s.length() > 500 ? s.substring(0, 500) : s;
    }

    // ------------------------------------------------------------------ 处方（OPD-07/08）

    /** 新建或修改处方草稿。 */
    @Transactional
    public RxVO saveDraft(Long visitId, Long rxId, RxForm f) {
        VisitContext v = visits.requireInProgress(visitId);
        Prescription rx;
        if (rxId == null) {
            rx = new Prescription();
            rx.setId(IdWorker.getId());
            rx.setRxNo(seq.next("RX_NO"));
            rx.setVisitType(ClinicalEntities.OPD);
            rx.setVisitId(visitId);
            rx.setPatientId(v.patientId());
            rx.setDeptId(v.deptId());
            Staff me = me();
            rx.setDoctorId(me.getId());
            rx.setDoctorName(me.getName());
            rx.setStatus(Prescription.DRAFT);
        } else {
            rx = rx(rxId);
            if (!rx.getVisitId().equals(visitId)) throw new BizException("error.validation", "visitId");
            if (!Prescription.DRAFT.equals(rx.getStatus())) throw new BizException("clinic.rxNotDraft");
        }
        Built b = build(v, rx.getId(), f);
        copyHeader(rx, f);
        rx.setTotalAmount(b.total());
        if (rxId == null) rxs.insert(rx);
        else if (rxs.updateById(rx) != 1) throw new BizException("error.concurrentUpdate");
        rxItems.delete(new LambdaQueryWrapper<PrescriptionItem>().eq(PrescriptionItem::getRxId, rx.getId()));
        b.items().forEach(rxItems::insert);
        return rxVO(rx(rx.getId()));
    }

    /** 修改草稿（就诊取自处方）。 */
    @Transactional
    public RxVO updateDraft(Long rxId, RxForm f) {
        return saveDraft(rx(rxId).getVisitId(), rxId, f);
    }

    /** 边开边校验：不保存，返回规则提示和计价结果。 */
    public CheckResult check(Long visitId, Long rxId, RxForm f) {
        VisitContext v = visits.requireInProgress(visitId);
        Built b = build(v, rxId, f);
        List<DrugRules.Alert> alerts = DrugRules.check(ruleContext(v, rxId, f), b.lines());
        Map<String, Drug> dm = drugs.mapByCodes(b.items().stream().map(PrescriptionItem::getDrugCode).toList());
        return new CheckResult(alerts, b.items().stream().map(i -> itemVO(i, dm.get(i.getDrugCode()))).toList(), b.total());
    }

    /** 签发。规则提示未处理完时不签发，返回提示由医生填理由或确认。 */
    @Transactional
    public SubmitResult submit(Long rxId, SubmitForm form) {
        Prescription rx = rx(rxId);
        if (!Prescription.DRAFT.equals(rx.getStatus())) throw new BizException("clinic.rxNotDraft");
        VisitContext v = visits.requireInProgress(rx.getVisitId());
        if (!me().getId().equals(rx.getDoctorId())) throw new BizException(HttpStatus.FORBIDDEN, "clinic.notYourRx");
        String diag = diagnosisText(v.id());
        RxForm f = formOf(rx);
        if (f.items().isEmpty()) throw new BizException("clinic.rxEmpty");
        Built b = build(v, rx.getId(), f);
        List<DrugRules.Alert> alerts = DrugRules.check(ruleContext(v, rx.getId(), f), b.lines());
        Map<String, String> reasons = form == null || form.reasons() == null ? Map.of() : form.reasons();
        boolean confirmed = form != null && Boolean.TRUE.equals(form.confirmed());
        if (!DrugRules.unresolved(alerts, reasons, confirmed).isEmpty()) return new SubmitResult(false, alerts, null);

        List<AlertRecord> records = alerts.stream().map(a -> new AlertRecord(a.key(), a.type(), a.level().name(), a.drugCode(),
                a.drugName(), a.args(), trim(reasons.get(a.key()), 200))).toList();
        // 费用按签发时刻的价格；明细先定主键，费用按行关联（退药、退费用）
        b.items().forEach(i -> i.setId(IdWorker.getId()));
        List<Charge> rows = charges.create(v.patientId(), v.id(), b.items().stream().map(i -> new SettlementService.ChargeLine(
                "DRUG", i.getDrugCode(), i.getQty(), v.deptId(), null, rx.getDoctorId(), ChargeService.SOURCE_RX, rx.getId(), i.getId())).toList());
        rxItems.delete(new LambdaQueryWrapper<PrescriptionItem>().eq(PrescriptionItem::getRxId, rx.getId()));
        for (int i = 0; i < b.items().size(); i++) {
            PrescriptionItem it = b.items().get(i);
            it.setUnitPrice(rows.get(i).getUnitPrice());
            it.setAmount(rows.get(i).getAmount());
            rxItems.insert(it);
        }
        // 药房：校验并预占库存（不足时整个签发回滚）
        RxPharmacyHook hook = pharmacy.getIfAvailable();
        if (hook != null) hook.submitted(new RxPharmacyHook.RxInfo(rx.getId(), rx.getRxNo(), rx.getRxKind(), v.patientId(), v.id(), v.deptId(),
                rx.getDoctorId(), rx.getDoctorName(), b.items().stream().map(i -> new RxPharmacyHook.RxItemInfo(i.getId(), i.getDrugCode(),
                i.getDrugName(), i.getSpec(), i.getQty(), i.getUnit())).toList()));
        rx.setTotalAmount(rows.stream().map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        rx.setDiagnosisText(diag);
        rx.setAlerts(records.isEmpty() ? null : json.writeValueAsString(records));
        rx.setStatus(Prescription.SUBMITTED);
        rx.setSubmittedAt(LocalDateTime.now());
        if (rxs.updateById(rx) != 1) throw new BizException("error.concurrentUpdate");
        return new SubmitResult(true, alerts, rxVO(rx(rx.getId())));
    }

    @Transactional
    public void deleteDraft(Long rxId) {
        Prescription rx = rx(rxId);
        if (!Prescription.DRAFT.equals(rx.getStatus())) throw new BizException("clinic.rxNotDraft");
        visits.requireViewable(rx.getVisitId());
        if (!me().getId().equals(rx.getDoctorId())) throw new BizException(HttpStatus.FORBIDDEN, "clinic.notYourRx");
        rxItems.delete(new LambdaQueryWrapper<PrescriptionItem>().eq(PrescriptionItem::getRxId, rxId));
        rxs.deleteById(rxId);
    }

    /** 作废已签发的处方：未缴费才能作废（已缴费须先退费）。 */
    @Transactional
    public RxVO cancelRx(Long rxId, String reason) {
        Prescription rx = rx(rxId);
        if (!Prescription.SUBMITTED.equals(rx.getStatus())) throw new BizException("clinic.rxNotSubmitted");
        visits.requireViewable(rx.getVisitId());
        if (!me().getId().equals(rx.getDoctorId())) throw new BizException(HttpStatus.FORBIDDEN, "clinic.notYourRx");
        if (reason == null || reason.isBlank()) throw new BizException("error.validation", "reason");
        // 先问药房（已发药要提示"先退药"），再作废费用（已缴费提示"先退费"）；同一事务，任一步失败整体回滚
        RxPharmacyHook hook = pharmacy.getIfAvailable();
        if (hook != null) hook.cancelled(rxId);
        charges.cancel(ChargeService.SOURCE_RX, rxId);
        rx.setStatus(Prescription.CANCELLED);
        rx.setCancelledAt(LocalDateTime.now());
        rx.setCancelledBy(me().getId());
        rx.setCancelReason(trim(reason, 200));
        if (rxs.updateById(rx) != 1) throw new BizException("error.concurrentUpdate");
        return rxVO(rx);
    }

    public RxVO rxView(Long rxId) {
        Prescription rx = rx(rxId);
        visits.requireViewable(rx.getVisitId());
        return rxVO(rx);
    }

    // ---------------- 处方：组装与计价

    private record Built(List<PrescriptionItem> items, List<DrugRules.Line> lines, BigDecimal total) {}

    private Built build(VisitContext v, Long rxId, RxForm f) {
        String kind = f.rxKind();
        if (!Prescription.WESTERN.equals(kind) && !Prescription.HERBAL.equals(kind)) throw new BizException("error.validation", "rxKind");
        if (f.rxType() != null && !RX_TYPES.contains(f.rxType())) throw new BizException("error.validation", "rxType");
        boolean herbal = Prescription.HERBAL.equals(kind);
        if (herbal) {
            if (!HERB_FORMS.contains(f.herbForm())) throw new BizException("error.validation", "herbForm");
            if (f.herbDoses() == null || f.herbDoses() < 1 || f.herbDoses() > 99) throw new BizException("error.validation", "herbDoses");
        }
        List<RxItemForm> forms = f.items() == null ? List.of() : f.items();
        if (forms.size() > (herbal ? 40 : 10)) throw new BizException("clinic.tooManyItems", herbal ? 40 : 10);
        Map<String, Drug> dm = drugs.mapByCodes(forms.stream().map(RxItemForm::drugCode).filter(Objects::nonNull).toList());
        Map<String, Frequency> fm = frequencies.mapByCodes(forms.stream().map(RxItemForm::frequency).filter(Objects::nonNull).toList());
        boolean wholePack = params.getBool("rx.wholePack", true);
        List<PrescriptionItem> list = new ArrayList<>();
        List<DrugRules.Line> lines = new ArrayList<>();
        int sort = 0;
        for (RxItemForm it : forms) {
            Drug d = dm.get(it.drugCode());
            if (d == null || !Integer.valueOf(1).equals(d.getStatus())) throw new BizException("catalog.codeNotFound", it.drugCode());
            boolean ok = herbal ? d.getDrugCategory().equals(f.herbForm()) : WESTERN_CATEGORIES.contains(d.getDrugCategory());
            if (!ok) throw new BizException("clinic.wrongDrugCategory", d.getName());
            if (it.dose() == null || it.dose().signum() <= 0) throw new BizException("clinic.doseRequired", d.getName());
            Frequency fr = it.frequency() == null ? null : fm.get(it.frequency());
            if (it.frequency() != null && fr == null) throw new BizException("catalog.codeNotFound", it.frequency());
            BigDecimal qty;
            if (herbal) {
                qty = it.dose().multiply(BigDecimal.valueOf(f.herbDoses()));
            } else {
                if (it.days() != null && (it.days() < 1 || it.days() > 366)) throw new BizException("error.validation", "days");
                qty = it.qty() != null && it.qty().signum() > 0 ? it.qty() : defaultQty(d, it.dose(), fr, it.days());
                qty = qty.setScale(d.getQtyDecimals() == null ? 0 : d.getQtyDecimals(), RoundingMode.CEILING);
                if (wholePack && d.getPackQty() != null && d.getPackQty().signum() > 0) {
                    BigDecimal packs = qty.divide(d.getPackQty(), 0, RoundingMode.CEILING);
                    qty = packs.max(BigDecimal.ONE).multiply(d.getPackQty()).stripTrailingZeros();
                }
            }
            PrescriptionItem x = new PrescriptionItem();
            x.setId(IdWorker.getId());
            x.setRxId(rxId);
            x.setSortNo(sort++);
            x.setGroupNo(herbal ? null : it.groupNo());
            x.setDrugCode(d.getCode());
            x.setDrugName(d.getName());
            x.setSpec(d.getSpec());
            x.setDose(it.dose());
            x.setDoseUnit(herbal ? d.getUnit() : d.getDoseUnit());
            x.setRoute(herbal ? null : (it.route() == null ? d.getDefaultRoute() : it.route()));
            x.setFrequency(herbal ? null : it.frequency());
            x.setDays(herbal ? null : it.days());
            x.setQty(qty);
            x.setUnit(d.getUnit());
            x.setSkinTest(Integer.valueOf(1).equals(d.getSkinTest()) ? 1 : 0);
            x.setDecoctMethod(herbal ? blankToNull(it.decoctMethod()) : null);
            x.setRemark(trim(it.remark(), 200));
            list.add(x);
            lines.add(new DrugRules.Line(info(d), it.dose(), fr == null ? null : fr.getTimes(), fr == null ? null : fr.getPeriodDays(), x.getDays()));
        }
        // 计价（当前价格）；签发时按签发时刻重新计价
        BigDecimal total = BigDecimal.ZERO;
        if (!list.isEmpty()) {
            List<Charge> priced = charges.quote(v.patientId(), v.id(), list.stream().map(i -> new SettlementService.ChargeLine(
                    "DRUG", i.getDrugCode(), i.getQty(), v.deptId(), null, null, ChargeService.SOURCE_RX, rxId, null)).toList());
            for (int i = 0; i < list.size(); i++) {
                list.get(i).setUnitPrice(priced.get(i).getUnitPrice());
                list.get(i).setAmount(priced.get(i).getAmount());
                total = total.add(priced.get(i).getAmount());
            }
        }
        return new Built(list, lines, total);
    }

    /** 默认总量（最小单位）：每次用量折算成最小单位 × 每日次数 × 天数；按需 / 立即 / 一次等没有次数的按 1 次。 */
    static BigDecimal defaultQty(Drug d, BigDecimal dose, Frequency fr, Integer days) {
        BigDecimal perDose = d.getDosePerUnit() != null && d.getDosePerUnit().signum() > 0
                ? dose.divide(d.getDosePerUnit(), 4, RoundingMode.HALF_UP) : dose;
        // 每次用量不足一个最小单位按一个算（片剂一般不拆分）
        perDose = perDose.setScale(0, RoundingMode.CEILING);
        int times = fr == null || fr.getTimes() == null ? 1 : fr.getTimes();
        int period = fr == null || fr.getPeriodDays() == null || fr.getPeriodDays() < 1 ? 1 : fr.getPeriodDays();
        int n = days == null || days < 1 ? 1 : days;
        BigDecimal administrations = BigDecimal.valueOf((long) times * n).divide(BigDecimal.valueOf(period), 0, RoundingMode.CEILING);
        return perDose.multiply(administrations.max(BigDecimal.ONE));
    }

    private void copyHeader(Prescription rx, RxForm f) {
        rx.setRxKind(f.rxKind());
        rx.setRxType(f.rxType() == null ? "NORMAL" : f.rxType());
        rx.setWeightKg(f.weightKg());
        boolean herbal = Prescription.HERBAL.equals(f.rxKind());
        rx.setHerbForm(herbal ? f.herbForm() : null);
        rx.setHerbDoses(herbal ? f.herbDoses() : null);
        rx.setDecoction(herbal ? (f.decoction() == null ? "SELF" : f.decoction()) : null);
        rx.setHerbFrequency(herbal ? blankToNull(f.herbFrequency()) : null);
        rx.setHerbUsage(herbal ? trim(f.herbUsage(), 200) : null);
    }

    private RxForm formOf(Prescription rx) {
        List<RxItemForm> list = rxItems.selectList(new LambdaQueryWrapper<PrescriptionItem>().eq(PrescriptionItem::getRxId, rx.getId())
                        .orderByAsc(PrescriptionItem::getSortNo))
                .stream().map(i -> new RxItemForm(i.getDrugCode(), i.getDose(), i.getRoute(), i.getFrequency(), i.getDays(),
                        Prescription.HERBAL.equals(rx.getRxKind()) ? null : i.getQty(), i.getGroupNo(), i.getDecoctMethod(), i.getRemark()))
                .toList();
        return new RxForm(rx.getRxKind(), rx.getRxType(), rx.getWeightKg(), rx.getHerbForm(), rx.getHerbDoses(), rx.getDecoction(),
                rx.getHerbFrequency(), rx.getHerbUsage(), list);
    }

    // ---------------- 处方：规则上下文

    private DrugRules.Context ruleContext(VisitContext v, Long rxId, RxForm f) {
        Patient p = patients.get(v.patientId());
        List<DrugRules.Allergen> allergens = patients.allergiesOf(p.getId()).stream()
                .map(a -> new DrugRules.Allergen(a.getAllergenCode(), a.getAllergenName())).toList();
        List<DrugRules.Interaction> rules = interactions.selectList(new LambdaQueryWrapper<InteractionRule>().eq(InteractionRule::getStatus, 1))
                .stream().map(r -> new DrugRules.Interaction(r.getFirstKind(), r.getFirstValue(), r.getSecondKind(), r.getSecondValue(),
                        r.getSeverity(), r.getDescription(), r.getDescriptionEn())).toList();
        return new DrugRules.Context(ageYears(p.getBirthDate()), f.weightKg(), params.getInt("rx.pediatricAge", 14), p.getAllergyStatus(),
                allergens, f.rxKind(), f.rxType(), f.herbDoses(), params.getInt("rx.normalMaxDays", 7),
                params.getInt("rx.emergencyMaxDays", 3), abxLevel(me()), otherActive(v, rxId), rules);
    }

    /** 其他仍在用的药：本次就诊其他已签发处方，以及近期处方中用药天数未结束的。 */
    private List<DrugRules.DrugInfo> otherActive(VisitContext v, Long rxId) {
        LocalDateTime now = LocalDateTime.now();
        List<Prescription> list = rxs.selectList(new LambdaQueryWrapper<Prescription>().eq(Prescription::getPatientId, v.patientId())
                .eq(Prescription::getStatus, Prescription.SUBMITTED).ne(rxId != null, Prescription::getId, rxId)
                .ge(Prescription::getSubmittedAt, now.minusDays(90)));
        if (list.isEmpty()) return List.of();
        Map<Long, Prescription> byId = list.stream().collect(Collectors.toMap(Prescription::getId, Function.identity()));
        List<PrescriptionItem> its = rxItems.selectList(new LambdaQueryWrapper<PrescriptionItem>().in(PrescriptionItem::getRxId, byId.keySet()));
        List<String> codes = its.stream().filter(i -> {
            Prescription r = byId.get(i.getRxId());
            if (r.getVisitId().equals(v.id())) return true;
            int days = Prescription.HERBAL.equals(r.getRxKind()) ? Optional.ofNullable(r.getHerbDoses()).orElse(1)
                    : Optional.ofNullable(i.getDays()).orElse(1);
            return r.getSubmittedAt().plusDays(days).isAfter(now);
        }).map(PrescriptionItem::getDrugCode).distinct().toList();
        Map<String, Drug> dm = drugs.mapByCodes(codes);
        return codes.stream().map(dm::get).filter(Objects::nonNull).map(ClinicService::info).toList();
    }

    static DrugRules.DrugInfo info(Drug d) {
        boolean herb = HERB_FORMS.contains(d.getDrugCategory());
        return new DrugRules.DrugInfo(d.getCode(), d.getName(), d.getDrugCategory(), d.getIngredient(), d.getDrugClass(),
                Integer.valueOf(1).equals(d.getSkinTest()), d.getAntibacterialLevel(), d.getMaxSingleDose(), d.getMaxDailyDose(),
                d.getPedMaxDosePerKg(), d.getPedMaxDailyPerKg(), herb ? d.getUnit() : d.getDoseUnit());
    }

    static Double ageYears(LocalDate birth) {
        if (birth == null) return null;
        Period p = Period.between(birth, LocalDate.now());
        return p.getYears() + p.getMonths() / 12.0 + p.getDays() / 365.0;
    }

    // ---------------- 处方：展示

    private List<RxVO> rxList(List<Prescription> list) {
        if (list.isEmpty()) return List.of();
        Map<Long, ChargeService.SourceStatus> st = charges.status(ChargeService.SOURCE_RX, list.stream().map(Prescription::getId).toList());
        Map<Long, List<PrescriptionItem>> its = rxItems.selectList(new LambdaQueryWrapper<PrescriptionItem>()
                        .in(PrescriptionItem::getRxId, list.stream().map(Prescription::getId).toList()).orderByAsc(PrescriptionItem::getSortNo))
                .stream().collect(Collectors.groupingBy(PrescriptionItem::getRxId));
        Map<String, Drug> dm = drugs.mapByCodes(its.values().stream().flatMap(List::stream).map(PrescriptionItem::getDrugCode).distinct().toList());
        RxPharmacyHook hook = pharmacy.getIfAvailable();
        Map<Long, RxPharmacyHook.PharmStatus> ph = hook == null ? Map.of() : hook.status(list.stream().map(Prescription::getId).toList());
        return list.stream().map(r -> rxVO(r, its.getOrDefault(r.getId(), List.of()), dm, st.get(r.getId()), ph.get(r.getId()))).toList();
    }

    private RxVO rxVO(Prescription r) { return rxList(List.of(r)).getFirst(); }

    /** 药房审方、发药用（权限与药房范围由药房接口校验）。 */
    public RxVO rxForPharmacy(Long rxId) {
        Prescription r = rxs.selectById(rxId);
        if (r == null) throw BizException.notFound("prescription");
        return rxVO(r);
    }

    /** 开方时查发药药房的可用库存。 */
    public RxPharmacyHook.Availability stock(String rxKind, Collection<String> drugCodes) {
        RxPharmacyHook hook = pharmacy.getIfAvailable();
        return hook == null ? null : hook.available(rxKind, drugCodes == null ? List.of() : drugCodes);
    }

    private RxVO rxVO(Prescription r, List<PrescriptionItem> its, Map<String, Drug> dm, ChargeService.SourceStatus st, RxPharmacyHook.PharmStatus ph) {
        List<AlertRecord> alerts = r.getAlerts() == null ? List.of() : json.readValue(r.getAlerts(), new TypeReference<List<AlertRecord>>() {});
        return new RxVO(r.getId(), r.getRxNo(), r.getRxKind(), r.getRxType(), r.getStatus(), r.getDiagnosisText(), r.getWeightKg(),
                r.getHerbForm(), r.getHerbDoses(), r.getDecoction(), r.getHerbFrequency(), r.getHerbUsage(), r.getTotalAmount(),
                st == null ? null : st.status(), r.getDoctorId(), r.getDoctorName(), r.getCreatedAt(), r.getSubmittedAt(),
                r.getCancelReason(), alerts, its.stream().map(i -> itemVO(i, dm.get(i.getDrugCode()))).toList(), ph);
    }

    private static RxItemVO itemVO(PrescriptionItem i, Drug d) {
        return new RxItemVO(i.getId(), i.getSortNo(), i.getGroupNo(), i.getDrugCode(), i.getDrugName(), d == null ? null : d.getNameEn(),
                i.getSpec(), i.getDose(), i.getDoseUnit(), i.getRoute(), i.getFrequency(), i.getDays(), i.getQty(), i.getUnit(),
                d == null ? null : d.getPackUnit(), d == null ? null : d.getPackQty(), i.getUnitPrice(), i.getAmount(),
                Integer.valueOf(1).equals(i.getSkinTest()), i.getDecoctMethod(), i.getRemark(), d == null ? null : d.getAntibacterialLevel());
    }

    private Prescription rx(Long id) {
        Prescription r = rxs.selectById(id);
        if (r == null) throw BizException.notFound("prescription");
        return r;
    }

    // ------------------------------------------------------------------ 检查检验 / 治疗处置（OPD-09/10，EXM-01）

    /** 开申请：按申请类型、执行科室、标本自动分单，每单一个全院唯一的申请号。 */
    @Transactional
    public List<RequestVO> createRequests(Long visitId, RequestForm f) {
        VisitContext v = visits.requireInProgress(visitId);
        String diag = diagnosisText(visitId);
        List<RequestItemForm> forms = f.items() == null ? List.of() : f.items();
        if (forms.isEmpty()) throw new BizException("error.validation", "items");
        Map<String, ClinicalItem> im = items.mapByCodes(forms.stream().map(RequestItemForm::itemCode).toList());
        Staff me = me();
        // 分单
        Map<String, List<RequestItemForm>> groups = new LinkedHashMap<>();
        Map<String, Long> groupDept = new HashMap<>();
        for (RequestItemForm it : forms) {
            ClinicalItem ci = im.get(it.itemCode());
            if (ci == null || !Integer.valueOf(1).equals(ci.getStatus()) || !Integer.valueOf(1).equals(ci.getForOutpatient()))
                throw new BizException("catalog.codeNotFound", it.itemCode());
            if (it.qty() != null && it.qty().signum() <= 0) throw new BizException("error.validation", "qty");
            Long exec = "FIXED".equals(ci.getExecMode()) && ci.getExecDeptId() != null ? ci.getExecDeptId()
                    : (f.execDeptId() != null ? f.execDeptId() : v.deptId());
            String key = ci.getRequestType() + "|" + exec + "|" + Objects.toString(ci.getSpecimen(), "");
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(it);
            groupDept.put(key, exec);
        }
        List<Request> created = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        for (var e : groups.entrySet()) {
            ClinicalItem first = im.get(e.getValue().getFirst().itemCode());
            Request r = new Request();
            r.setId(IdWorker.getId());
            r.setReqNo(seq.next("REQ_NO"));
            r.setVisitType(ClinicalEntities.OPD);
            r.setVisitId(visitId);
            r.setPatientId(v.patientId());
            r.setDeptId(v.deptId());
            r.setDoctorId(me.getId());
            r.setDoctorName(me.getName());
            r.setRequestType(first.getRequestType());
            r.setExecDeptId(groupDept.get(e.getKey()));
            r.setSpecimen(first.getSpecimen());
            r.setClinicalNote(trim(f.clinicalNote(), 500));
            r.setDiagnosisText(diag);
            r.setStatus(Request.SUBMITTED);
            r.setSubmittedAt(now);
            BigDecimal total = BigDecimal.ZERO;
            List<RequestItem> rows = new ArrayList<>();
            int sort = 0;
            for (RequestItemForm it : e.getValue()) {
                ClinicalItem ci = im.get(it.itemCode());
                BigDecimal qty = it.qty() == null ? BigDecimal.ONE : it.qty();
                List<ClinicalItemCharge> lines = itemCharges.lines(ci.getCode());
                if (lines.isEmpty()) throw new BizException("clinic.itemNoCharge", ci.getName());
                // 明细先定主键，费用按行关联（部分退费时撤销对应项目）
                Long itemId = IdWorker.getId();
                List<Charge> cs = charges.create(v.patientId(), visitId, lines.stream().map(l -> new SettlementService.ChargeLine(
                        l.getChargeType(), l.getChargeCode(), l.getQty().multiply(qty), v.deptId(), r.getExecDeptId(), me.getId(),
                        ChargeService.SOURCE_REQ, r.getId(), itemId)).toList());
                BigDecimal amount = cs.stream().map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
                RequestItem ri = new RequestItem();
                ri.setId(itemId);
                ri.setRequestId(r.getId());
                ri.setSortNo(sort++);
                ri.setItemCode(ci.getCode());
                ri.setItemName(ci.getName());
                ri.setItemNameEn(ci.getNameEn());
                ri.setQty(qty);
                ri.setUnit(ci.getUnit());
                ri.setAmount(amount);
                rows.add(ri);
                total = total.add(amount);
            }
            r.setTotalAmount(total);
            requests.insert(r);
            rows.forEach(requestItems::insert);
            created.add(r);
            RequestExamHook hook = exam.getIfAvailable();
            if (hook != null && hook.handles(r.getRequestType()))
                hook.submitted(new RequestExamHook.RequestInfo(r.getId(), r.getReqNo(), r.getRequestType(), r.getVisitType(), visitId,
                        v.visitNo(), v.patientId(), v.deptId(), me.getId(), me.getName(), r.getExecDeptId(), r.getSpecimen(), r.getClinicalNote(),
                        diag, rows.stream().map(x -> new RequestExamHook.ItemInfo(x.getId(), x.getItemCode(), x.getItemName(), x.getItemNameEn())).toList()));
        }
        return requestList(created);
    }

    @Transactional
    public RequestVO cancelRequest(Long id, String reason) {
        Request r = requests.selectById(id);
        if (r == null) throw BizException.notFound("request");
        visits.requireViewable(r.getVisitId());
        if (!Request.SUBMITTED.equals(r.getStatus())) throw new BizException("clinic.requestNotSubmitted");
        if (!me().getId().equals(r.getDoctorId())) throw new BizException(HttpStatus.FORBIDDEN, "clinic.notYourRx");
        if (reason == null || reason.isBlank()) throw new BizException("error.validation", "reason");
        charges.cancel(ChargeService.SOURCE_REQ, id);
        RequestExamHook hook = exam.getIfAvailable();
        if (hook != null && hook.handles(r.getRequestType())) hook.cancelled(id);
        r.setStatus(Request.CANCELLED);
        r.setCancelledAt(LocalDateTime.now());
        r.setCancelledBy(me().getId());
        r.setCancelReason(trim(reason, 200));
        if (requests.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        return requestList(List.of(r)).getFirst();
    }

    private List<RequestVO> requestList(List<Request> list) {
        if (list.isEmpty()) return List.of();
        List<Long> ids = list.stream().map(Request::getId).toList();
        Map<Long, ChargeService.SourceStatus> st = charges.status(ChargeService.SOURCE_REQ, ids);
        Map<Long, List<RequestItem>> its = requestItems.selectList(new LambdaQueryWrapper<RequestItem>().in(RequestItem::getRequestId, ids)
                .orderByAsc(RequestItem::getSortNo)).stream().collect(Collectors.groupingBy(RequestItem::getRequestId));
        RequestExamHook hook = exam.getIfAvailable();
        Map<Long, RequestExamHook.ExamStatus> ex = hook == null ? Map.of() : hook.status(ids);
        return list.stream().map(r -> {
            Dept ed = r.getExecDeptId() == null ? null : depts.get(r.getExecDeptId());
            ChargeService.SourceStatus s = st.get(r.getId());
            return new RequestVO(r.getId(), r.getReqNo(), r.getRequestType(), r.getExecDeptId(), ed == null ? null : ed.getName(),
                    ed == null ? null : ed.getNameEn(), r.getSpecimen(), r.getClinicalNote(), r.getDiagnosisText(), r.getStatus(),
                    r.getTotalAmount(), s == null ? null : s.status(), r.getDoctorId(), r.getDoctorName(), r.getSubmittedAt(),
                    r.getCancelReason(), its.getOrDefault(r.getId(), List.of()).stream().map(i -> new RequestItemVO(i.getItemCode(),
                            i.getItemName(), i.getItemNameEn(), i.getQty(), i.getUnit(), i.getAmount())).toList(), ex.get(r.getId()));
        }).toList();
    }

    // ------------------------------------------------------------------ 诊结、历次就诊

    /** 诊结：须有主诊断，且没有未签发的处方草稿。病历未提交不拦截（前端提醒，按就诊统计）。 */
    @Transactional
    public FinishResult finish(Long visitId) {
        visits.requireInProgress(visitId);
        if (diagnosisList(visitId).stream().noneMatch(DiagnosisVO::main)) throw new BizException("clinic.mainDiagnosisRequired");
        long drafts = rxs.selectCount(new LambdaQueryWrapper<Prescription>().eq(Prescription::getVisitId, visitId)
                .eq(Prescription::getStatus, Prescription.DRAFT));
        if (drafts > 0) throw new BizException("clinic.draftsPending", drafts);
        VisitContext v = visits.finish(visitId);
        return new FinishResult(v, emr.statusByVisit(List.of(visitId)).get(visitId));
    }

    /** 患者既往门诊就诊（含诊断、处方、申请、病历状态），供医生接诊时查看。 */
    public List<HistoryVisit> history(Long visitId, int limit) {
        VisitContext cur = visits.requireViewable(visitId);
        List<DoctorVisitService.HistoryRow> rows = visits.history(cur.patientId(), limit).stream()
                .filter(r -> !r.visitId().equals(visitId)).toList();
        if (rows.isEmpty()) return List.of();
        List<Long> ids = rows.stream().map(DoctorVisitService.HistoryRow::visitId).toList();
        Map<Long, List<RxVO>> rxBy = new HashMap<>();
        rxs.selectList(new LambdaQueryWrapper<Prescription>().in(Prescription::getVisitId, ids)
                        .ne(Prescription::getStatus, Prescription.DRAFT).orderByAsc(Prescription::getCreatedAt))
                .stream().collect(Collectors.groupingBy(Prescription::getVisitId))
                .forEach((vid, list) -> rxBy.put(vid, rxList(list)));
        Map<Long, List<RequestVO>> reqBy = new HashMap<>();
        List<Request> reqs = requests.selectList(new LambdaQueryWrapper<Request>().in(Request::getVisitId, ids).orderByAsc(Request::getCreatedAt));
        Map<Long, Long> reqVisit = reqs.stream().collect(Collectors.toMap(Request::getId, Request::getVisitId));
        requestList(reqs).forEach(r -> reqBy.computeIfAbsent(reqVisit.get(r.id()), k -> new ArrayList<>()).add(r));
        Map<Long, String> emrSt = emr.statusByVisit(ids);
        return rows.stream().map(r -> new HistoryVisit(r, diagnosisList(r.visitId()), rxBy.getOrDefault(r.visitId(), List.of()),
                reqBy.getOrDefault(r.visitId(), List.of()), emrSt.get(r.visitId()))).toList();
    }

    // ------------------------------------------------------------------ 工具

    private Staff me() {
        Long sid = CurrentUser.get().staffId();
        if (sid == null) throw new BizException(HttpStatus.FORBIDDEN, "opd.notDoctor");
        return staff.get(sid);
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private static String trim(String s, int max) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }
}
