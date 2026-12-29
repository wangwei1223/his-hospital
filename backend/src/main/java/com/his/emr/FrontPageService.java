package com.his.emr;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.audit.AuditService;
import com.his.billing.InpatientSettleService;
import com.his.catalog.CatalogServices.DrugService;
import com.his.catalog.CodeMap;
import com.his.catalog.CodeMapService;
import com.his.catalog.Drug;
import com.his.catalog.Icd;
import com.his.catalog.IcdService;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import com.his.common.util.Masking;
import com.his.emr.EmrEntities.DocumentMapper;
import com.his.emr.EmrEntities.EmrDocument;
import com.his.emr.FrontPageEntities.*;
import com.his.ipd.AdmissionService;
import com.his.ipd.AdmissionService.AdmissionVO;
import com.his.ipd.AdmissionService.StayVO;
import com.his.org.DeptService;
import com.his.org.Institution;
import com.his.org.InstitutionService;
import com.his.org.StaffService;
import com.his.patient.Allergy;
import com.his.patient.Patient;
import com.his.patient.PatientDtos.SensitiveVO;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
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
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 住院病案首页（EMR-07）。
 * <ul>
 *   <li>首次打开时从患者档案、住院记录、出院记录、费用自动带入；系统字段（姓名、住院时间、科室、住院天数等）和费用每次保存重新计算，不能手改</li>
 *   <li>医生填写 → 提交（必填与逻辑校验，有错误不能提交）→ 病案室编码员审核编码（可修改诊断、手术编码）→ 通过后锁定，或退回医生修改</li>
 *   <li>医生提交时的诊断与手术留存快照，编码员改动后可对照</li>
 *   <li>身份证号、电话、地址类字段 SM4 加密存储，接口返回脱敏值；打印明文需 patient:sensitive 权限并记审计</li>
 * </ul>
 */
@Service
public class FrontPageService {
    public static final String DRAFT = "DRAFT", SUBMITTED = "SUBMITTED", RETURNED = "RETURNED", CODED = "CODED", NONE = "NONE";
    public static final String OUTPATIENT = "OUTPATIENT", MAIN = "MAIN", OTHER = "OTHER", EXTERNAL = "EXTERNAL", PATHOLOGY = "PATHOLOGY";
    static final List<String> KINDS = List.of(OUTPATIENT, MAIN, OTHER, EXTERNAL, PATHOLOGY);
    static final String STAGE_SUBMIT = "SUBMIT", STAGE_CODE = "CODE";
    static final String ERROR = "ERROR", WARN = "WARN";
    static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 系统字段：每次保存重新计算，不能修改 */
    static final Set<String> SYSTEM_KEYS = Set.of("orgName", "orgCode", "admitTimes", "recordNo", "admissionNo", "name", "gender", "birthDate",
            "age", "ageMonths", "admitTime", "admitDept", "admitWard", "transferDepts", "dischargeTime", "dischargeDept", "dischargeWard", "losDays");
    /** 费用：F01~F24 为首页 24 项，F09a 临床物理治疗费、F10a 麻醉费、F10b 手术费、F13a 抗菌药物费用 */
    static final List<String> FEE_ITEMS;
    static final List<String> FEE_KEYS;
    static {
        List<String> items = new ArrayList<>();
        for (int i = 1; i <= 24; i++) items.add(String.format("F%02d", i));
        FEE_ITEMS = List.copyOf(items);
        List<String> keys = new ArrayList<>(items);
        keys.addAll(List.of("F09a", "F10a", "F10b", "F13a", "feeTotal", "feeSelf"));
        FEE_KEYS = List.copyOf(keys);
    }
    /** 医生填写的字段 */
    static final Set<String> DOCTOR_KEYS = Set.of("payMethod", "healthCardNo", "nationality", "newbornBirthWeight", "newbornAdmitWeight",
            "birthplace", "nativePlace", "ethnicity", "idType", "occupation", "marital", "currentPostcode", "householdPostcode", "workUnit",
            "workPostcode", "contactName", "contactRelation", "admitRoute", "pathologyNo", "allergyFlag", "allergyDrugs", "autopsy", "abo", "rh",
            "director", "chief", "attending", "resident", "primaryNurse", "refresher", "intern", "dischargeWay", "receivingOrg", "readmit31",
            "readmitPurpose", "comaBeforeD", "comaBeforeH", "comaBeforeM", "comaAfterD", "comaAfterH", "comaAfterM");
    /** 编码员填写的字段（编码员由系统按审核人填写） */
    static final Set<String> CODER_KEYS = Set.of("qualityGrade", "qcDoctor", "qcNurse", "qcDate");
    /** 敏感字段：加密存储、脱敏返回 */
    static final List<String> SECRET_KEYS = List.of("idNo", "phone", "currentAddress", "householdAddress", "workAddress", "workPhone",
            "contactAddress", "contactPhone");
    static final List<String> REQUIRED = List.of("payMethod", "nationality", "occupation", "marital", "contactName", "contactRelation",
            "admitRoute", "admitTime", "admitDept", "dischargeTime", "dischargeDept", "losDays", "allergyFlag", "abo", "rh", "dischargeWay",
            "readmit31", "director", "attending", "resident", "primaryNurse");
    static final List<String> RECOMMENDED = List.of("birthplace", "nativePlace", "chief");
    static final int MAX_VALUE = 500, MAX_ROWS = 40;
    static final Pattern MORPH = Pattern.compile("^M\\d{4}/\\d$");
    static final Pattern NUMBERING = Pattern.compile("(?:^|(?<=[\\s；;，,、]))\\d{1,2}[.、．)）]\\s*");
    static final Set<String> WRITABLE_ADMISSION = Set.of("IN_WARD", "TRANSFERRING", "DISCHARGED", "SETTLED");
    static final Set<String> DISCHARGED_ADMISSION = Set.of("DISCHARGED", "SETTLED");

    private final FrontPageMapper pages;
    private final FpDiagnosisMapper diags;
    private final FpOperationMapper ops;
    private final FpLogMapper logs;
    private final DocumentMapper docs;
    private final AdmissionService admissions;
    private final PatientService patients;
    private final StaffService staff;
    private final DeptService depts;
    private final InstitutionService institution;
    private final IcdService icd;
    private final CodeMapService codeMaps;
    private final DrugService drugs;
    private final InpatientSettleService settle;
    private final ParamService params;
    private final SmCrypto crypto;
    private final AuditService audit;
    private final JsonMapper json;
    private final ArchiveGuard archive;

    public FrontPageService(FrontPageMapper pages, FpDiagnosisMapper diags, FpOperationMapper ops, FpLogMapper logs, DocumentMapper docs,
                            AdmissionService admissions, PatientService patients, StaffService staff, DeptService depts,
                            InstitutionService institution, IcdService icd, CodeMapService codeMaps, DrugService drugs,
                            InpatientSettleService settle, ParamService params, SmCrypto crypto, AuditService audit, JsonMapper json,
                            ArchiveGuard archive) {
        this.pages = pages; this.diags = diags; this.ops = ops; this.logs = logs; this.docs = docs; this.admissions = admissions;
        this.patients = patients; this.staff = staff; this.depts = depts; this.institution = institution; this.icd = icd;
        this.codeMaps = codeMaps; this.drugs = drugs; this.settle = settle; this.params = params; this.crypto = crypto;
        this.audit = audit; this.json = json; this.archive = archive;
    }

    // ------------------------------------------------------------------ DTO

    public record Diag(String kind, String code, String name, String admitCondition) {}
    public record Op(String code, String name, LocalDateTime opDate, Integer opLevel, String surgeon, String assistant1, String assistant2,
                     String incision, String healing, String anesthesia, String anesthetist) {}
    public record Snapshot(List<Diag> diagnoses, List<Op> operations) {}
    /** 校验问题：level ERROR 不能提交 / WARN 提示；field 为字段键（界面定位），args 为提示参数 */
    public record Issue(String level, String key, String field, List<String> args) {}
    public record LogRow(String action, String statusAfter, String operatorName, String comment, LocalDateTime createdAt) {}
    public record PageVO(Long id, Long admissionId, String admissionNo, Long patientId, String status, int version, Map<String, String> data,
                         Map<String, String> secret, boolean secretPlain, List<Diag> diagnoses, List<Op> operations, Snapshot doctorSnapshot,
                         String submittedName, LocalDateTime submittedAt, String codedName, LocalDateTime codedAt, String returnReason,
                         boolean canEdit, boolean canSubmit, boolean canCode, String admissionStatus, List<LogRow> logs,
                         boolean archived) {}
    /** secret：只传修改过的敏感字段（空串 = 清空，不传 = 不变） */
    public record SaveForm(Integer baseVersion, Map<String, String> data, Map<String, String> secret, List<Diag> diagnoses, List<Op> operations) {}
    public record ActionResult(boolean ok, List<Issue> issues, PageVO page) {}
    public record ReasonForm(String reason) {}
    public record WorkRow(Long admissionId, String admissionNo, Long patientId, String patientName, String patientNo, String genderCode, String age,
                          String deptName, String deptNameEn, String doctorName, LocalDateTime dischargedAt, int days, String admissionStatus,
                          Long frontPageId, String status, String mainDiagCode, String mainDiagName, BigDecimal totalFee, String submittedName,
                          LocalDateTime submittedAt, String codedName, LocalDateTime codedAt, String returnReason) {}
    public record Worklist(List<WorkRow> rows, Map<String, Integer> counts) {}

    // ------------------------------------------------------------------ 查询

    /** 某次住院的首页；还没建立时返回 null。 */
    public PageVO byAdmission(Long admissionId) {
        AdmissionVO a = access(admissionId);
        FrontPage fp = pages.selectOne(new LambdaQueryWrapper<FrontPage>().eq(FrontPage::getAdmissionId, admissionId));
        return fp == null ? null : vo(fp, a, false);
    }

    public PageVO get(Long id) {
        FrontPage fp = page(id);
        return vo(fp, access(fp.getAdmissionId()), false);
    }

    /** 打印：有 patient:sensitive 权限时返回敏感字段明文并记审计，否则为脱敏值。 */
    public PageVO forPrint(Long id) {
        FrontPage fp = page(id);
        AdmissionVO a = access(fp.getAdmissionId());
        boolean plain = CurrentUser.get().permissions().contains("patient:sensitive");
        if (plain) audit.record("VIEW_SENSITIVE", "EMR", "EMR_FRONT_PAGE", String.valueOf(id), a.admissionNo(), true, null);
        return vo(fp, a, plain);
    }

    /** 编码工作单：某段时间出院的患者及首页状态（NONE = 未建首页）。 */
    public Worklist worklist(LocalDate from, LocalDate to, Long deptId, String keyword, String status) {
        LocalDate t = to == null ? LocalDate.now() : to;
        LocalDate f = from == null ? t.minusDays(30) : from;
        List<AdmissionVO> list = admissions.discharged(f, t, deptId, keyword);
        Map<Long, FrontPage> fps = new HashMap<>();
        if (!list.isEmpty()) {
            for (FrontPage fp : pages.selectList(new LambdaQueryWrapper<FrontPage>()
                    .select(FrontPage.class, c -> !c.getColumn().equals("data") && !c.getColumn().equals("secret_enc") && !c.getColumn().equals("doctor_snapshot"))
                    .in(FrontPage::getAdmissionId, list.stream().map(AdmissionVO::id).toList()))) fps.put(fp.getAdmissionId(), fp);
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String s : List.of(NONE, DRAFT, SUBMITTED, RETURNED, CODED)) counts.put(s, 0);
        List<WorkRow> rows = new ArrayList<>();
        for (AdmissionVO a : list) {
            FrontPage fp = fps.get(a.id());
            String st = fp == null ? NONE : fp.getStatus();
            counts.merge(st, 1, Integer::sum);
            if (status != null && !status.isBlank() && !status.equals(st)) continue;
            rows.add(new WorkRow(a.id(), a.admissionNo(), a.patientId(), a.patientName(), a.patientNo(), a.genderCode(), a.age(), a.deptName(),
                    a.deptNameEn(), a.doctorName(), a.dischargedAt(), a.days(), a.status(), fp == null ? null : fp.getId(), st,
                    fp == null ? null : fp.getMainDiagCode(), fp == null ? null : fp.getMainDiagName(), fp == null ? null : fp.getTotalFee(),
                    fp == null ? null : fp.getSubmittedName(), fp == null ? null : fp.getSubmittedAt(), fp == null ? null : fp.getCodedName(),
                    fp == null ? null : fp.getCodedAt(), fp == null ? null : fp.getReturnReason()));
        }
        return new Worklist(rows, counts);
    }

    // ------------------------------------------------------------------ 终末质控、归档使用

    /** 首页状态与主要诊断（终末质控、归档用，不校验数据范围）。没有首页时 status 为 NONE。 */
    public record Brief(Long id, String status, String mainDiagCode, String mainDiagName, Long submittedBy, String submittedName) {}

    public Map<Long, Brief> briefs(Collection<Long> admissionIds) {
        Map<Long, Brief> out = new HashMap<>();
        if (admissionIds == null || admissionIds.isEmpty()) return out;
        for (FrontPage fp : pages.selectList(new LambdaQueryWrapper<FrontPage>()
                .select(FrontPage::getId, FrontPage::getAdmissionId, FrontPage::getStatus, FrontPage::getMainDiagCode,
                        FrontPage::getMainDiagName, FrontPage::getSubmittedBy, FrontPage::getSubmittedName)
                .in(FrontPage::getAdmissionId, admissionIds)))
            out.put(fp.getAdmissionId(), new Brief(fp.getId(), fp.getStatus(), fp.getMainDiagCode(), fp.getMainDiagName(),
                    fp.getSubmittedBy(), fp.getSubmittedName()));
        return out;
    }

    /** 按主要诊断（编码前缀或名称）找住院 ID（归档病案检索用）。 */
    public Set<Long> admissionsByDiagnosis(String keyword) {
        String k = keyword == null ? "" : keyword.trim();
        if (k.isEmpty()) return null;
        Set<Long> out = new HashSet<>();
        pages.selectList(new LambdaQueryWrapper<FrontPage>().select(FrontPage::getAdmissionId)
                        .and(w -> w.likeRight(FrontPage::getMainDiagCode, k.toUpperCase()).or().like(FrontPage::getMainDiagName, k))
                        .last("LIMIT 2000"))
                .forEach(fp -> out.add(fp.getAdmissionId()));
        return out;
    }

    /** 首页按提交标准校验的错误数（终末质控自动检查用）；没有首页返回 -1。 */
    public int submitErrors(Long admissionId) {
        FrontPage fp = pages.selectOne(new LambdaQueryWrapper<FrontPage>().eq(FrontPage::getAdmissionId, admissionId));
        if (fp == null) return -1;
        return (int) issues(fp, admissions.view(admissionId), STAGE_SUBMIT).stream().filter(i -> ERROR.equals(i.level())).count();
    }

    /** 终末质控退回整改：已提交、已审核的首页退回医生（不要求编码权限）；已是填写中、已退回的不变。返回是否退回了。 */
    @Transactional
    public boolean returnForQc(Long admissionId, String reason) {
        FrontPage fp = pages.selectOne(new LambdaQueryWrapper<FrontPage>().eq(FrontPage::getAdmissionId, admissionId));
        if (fp == null || (!SUBMITTED.equals(fp.getStatus()) && !CODED.equals(fp.getStatus()))) return false;
        archive.check(admissionId);
        fp.setStatus(RETURNED);
        fp.setReturnReason(reason);
        clearCoded(fp);
        pages.updateById(fp);
        log(fp, "RETURN", reason);
        return true;
    }

    // ------------------------------------------------------------------ 医生：建立、保存、重新带入、提交

    @Transactional
    public PageVO create(Long admissionId) {
        AdmissionVO a = doctorAccess(admissionId);
        archive.check(admissionId);
        FrontPage exist = pages.selectOne(new LambdaQueryWrapper<FrontPage>().eq(FrontPage::getAdmissionId, admissionId));
        if (exist != null) return vo(exist, a, false);
        if (!WRITABLE_ADMISSION.contains(a.status())) throw new BizException("emr.admissionNotWritable");
        Patient p = patients.get(a.patientId());
        Map<String, String> data = new TreeMap<>(defaults(a, p));
        FrontPage fp = new FrontPage();
        fp.setAdmissionId(admissionId);
        fp.setPatientId(a.patientId());
        fp.setStatus(DRAFT);
        fp.setVersion(0);
        Map<String, String> secret = defaultSecret(p.getId());
        fp.setSecretEnc(encryptSecret(secret));
        List<Diag> ds = defaultDiagnoses(a);
        refreshSystem(fp, data, a, p, ds);
        pages.insert(fp);
        replaceDiagnoses(fp.getId(), ds);
        log(fp, "CREATE", null);
        return vo(fp, a, false);
    }

    /** 医生保存（填写中、已退回）；编码员保存（待编码审核：只改诊断、手术编码和病案质量）。 */
    @Transactional
    public PageVO save(Long id, SaveForm f) {
        FrontPage fp = page(id);
        archive.check(fp.getAdmissionId());
        AdmissionVO a = access(fp.getAdmissionId());
        if (canEdit(fp, a)) applyDoctor(fp, a, f);
        else if (canCode(fp)) applyCoder(fp, a, f);
        else throw new BizException(HttpStatus.CONFLICT, "emr.fp.locked");
        return vo(fp, a, false);
    }

    /** 从患者档案、住院记录、出院记录重新带入（覆盖可带入的字段与门诊、出院诊断；外部原因、病理诊断、手术保留）。 */
    @Transactional
    public PageVO refresh(Long id) {
        FrontPage fp = page(id);
        archive.check(fp.getAdmissionId());
        AdmissionVO a = doctorAccess(fp.getAdmissionId());
        if (!canEdit(fp, a)) throw new BizException(HttpStatus.CONFLICT, "emr.fp.locked");
        Patient p = patients.get(a.patientId());
        Map<String, String> data = readData(fp);
        defaults(a, p).forEach((k, v) -> { if (v != null && !v.isBlank()) data.put(k, v); });
        Map<String, String> secret = readSecret(fp);
        defaultSecret(p.getId()).forEach((k, v) -> { if (v != null && !v.isBlank()) secret.put(k, v); });
        fp.setSecretEnc(encryptSecret(secret));
        List<Diag> ds = new ArrayList<>(defaultDiagnoses(a));
        for (Diag d : diagnoses(fp.getId())) if (EXTERNAL.equals(d.kind()) || PATHOLOGY.equals(d.kind())) ds.add(d);
        refreshSystem(fp, data, a, p, ds);
        pages.updateById(fp);
        replaceDiagnoses(fp.getId(), ds);
        log(fp, "REFRESH", null);
        return vo(fp, a, false);
    }

    /** 当前保存的内容按提交（医生）或审核（编码员）的标准校验。 */
    public List<Issue> check(Long id) {
        FrontPage fp = page(id);
        AdmissionVO a = access(fp.getAdmissionId());
        return issues(fp, a, canCode(fp) ? STAGE_CODE : STAGE_SUBMIT);
    }

    @Transactional
    public ActionResult submit(Long id, SaveForm f) {
        FrontPage fp = page(id);
        archive.check(fp.getAdmissionId());
        AdmissionVO a = doctorAccess(fp.getAdmissionId());
        if (!canEdit(fp, a)) throw new BizException(HttpStatus.CONFLICT, "emr.fp.locked");
        if (f != null) applyDoctor(fp, a, f);
        if (!DISCHARGED_ADMISSION.contains(a.status())) throw new BizException("emr.fp.notDischarged");
        List<Issue> is = issues(fp, a, STAGE_SUBMIT);
        if (is.stream().anyMatch(i -> ERROR.equals(i.level()))) return new ActionResult(false, is, vo(fp, a, false));
        SessionUser u = CurrentUser.get();
        fp.setStatus(SUBMITTED);
        fp.setSubmittedBy(u.userId());
        fp.setSubmittedName(u.displayName());
        fp.setSubmittedAt(LocalDateTime.now());
        fp.setReturnReason(null);
        fp.setDoctorSnapshot(json.writeValueAsString(new Snapshot(diagnoses(fp.getId()), operations(fp.getId()))));
        pages.updateById(fp);
        log(fp, "SUBMIT", null);
        return new ActionResult(true, is, vo(fp, a, false));
    }

    // ------------------------------------------------------------------ 编码员：审核通过、退回、撤销审核

    @Transactional
    public ActionResult code(Long id, SaveForm f) {
        FrontPage fp = page(id);
        archive.check(fp.getAdmissionId());
        AdmissionVO a = access(fp.getAdmissionId());
        if (!canCode(fp)) throw new BizException(HttpStatus.CONFLICT, "emr.fp.notSubmitted");
        if (f != null) applyCoder(fp, a, f);
        List<Issue> is = issues(fp, a, STAGE_CODE);
        if (is.stream().anyMatch(i -> ERROR.equals(i.level()))) return new ActionResult(false, is, vo(fp, a, false));
        SessionUser u = CurrentUser.get();
        Map<String, String> data = readData(fp);
        data.put("coder", u.displayName());
        if (blank(data.get("qcDate"))) data.put("qcDate", LocalDate.now().toString());
        fp.setData(json.writeValueAsString(data));
        fp.setStatus(CODED);
        fp.setCodedBy(u.userId());
        fp.setCodedName(u.displayName());
        fp.setCodedAt(LocalDateTime.now());
        pages.updateById(fp);
        log(fp, "CODE", null);
        return new ActionResult(true, is, vo(fp, a, false));
    }

    @Transactional
    public PageVO returnToDoctor(Long id, ReasonForm f) {
        FrontPage fp = page(id);
        archive.check(fp.getAdmissionId());
        AdmissionVO a = access(fp.getAdmissionId());
        requireCoder();
        if (!SUBMITTED.equals(fp.getStatus()) && !CODED.equals(fp.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.fp.notReturnable");
        String reason = reason(f);
        fp.setStatus(RETURNED);
        fp.setReturnReason(reason);
        clearCoded(fp);
        pages.updateById(fp);
        log(fp, "RETURN", reason);
        return vo(fp, a, false);
    }

    @Transactional
    public PageVO reopen(Long id, ReasonForm f) {
        FrontPage fp = page(id);
        archive.check(fp.getAdmissionId());
        AdmissionVO a = access(fp.getAdmissionId());
        requireCoder();
        if (!CODED.equals(fp.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.fp.notCoded");
        String reason = reason(f);
        fp.setStatus(SUBMITTED);
        clearCoded(fp);
        pages.updateById(fp);
        log(fp, "REOPEN", reason);
        return vo(fp, a, false);
    }

    private void clearCoded(FrontPage fp) {
        fp.setCodedBy(null);
        fp.setCodedName(null);
        fp.setCodedAt(null);
        Map<String, String> data = readData(fp);
        data.remove("coder");
        fp.setData(json.writeValueAsString(data));
    }

    private static String reason(ReasonForm f) {
        String r = f == null || f.reason() == null ? "" : f.reason().trim();
        if (r.isEmpty()) throw new BizException("emr.fp.reasonRequired");
        if (r.length() > MAX_VALUE) throw new BizException("error.validation", "reason");
        return r;
    }

    // ------------------------------------------------------------------ 权限与状态

    private static boolean has(String perm) { return CurrentUser.get().permissions().contains(perm); }
    private static boolean isCoder() { return has("emr:coding"); }

    private static void requireCoder() { if (!isCoder()) throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden"); }

    /** 编码员、质控员可查阅全院；医生按住院数据范围校验。 */
    private AdmissionVO access(Long admissionId) {
        if (!isCoder() && !has("emr:qc") && !has("emr:finalqc") && !has("emr:archive")) admissions.orderContext(admissionId);
        return admissions.view(admissionId);
    }

    private AdmissionVO doctorAccess(Long admissionId) {
        if (!has("emr:write")) throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden");
        admissions.orderContext(admissionId);
        return admissions.view(admissionId);
    }

    private static boolean canEdit(FrontPage fp, AdmissionVO a) {
        return has("emr:write") && (DRAFT.equals(fp.getStatus()) || RETURNED.equals(fp.getStatus())) && WRITABLE_ADMISSION.contains(a.status());
    }

    private static boolean canCode(FrontPage fp) { return isCoder() && SUBMITTED.equals(fp.getStatus()); }

    private FrontPage page(Long id) {
        FrontPage fp = pages.selectById(id);
        if (fp == null) throw BizException.notFound("frontPage");
        return fp;
    }

    private static void versionCheck(FrontPage fp, Integer base) {
        if (base == null || base.intValue() != fp.getVersion()) throw new BizException(HttpStatus.CONFLICT, "emr.fp.versionConflict");
    }

    // ------------------------------------------------------------------ 保存

    private void applyDoctor(FrontPage fp, AdmissionVO a, SaveForm f) {
        versionCheck(fp, f.baseVersion());
        Map<String, String> data = readData(fp);
        if (f.data() != null) for (String k : DOCTOR_KEYS) if (f.data().containsKey(k)) put(data, k, f.data().get(k));
        if (f.secret() != null) {
            Map<String, String> secret = readSecret(fp);
            for (String k : SECRET_KEYS) if (f.secret().containsKey(k) && f.secret().get(k) != null) put(secret, k, f.secret().get(k));
            fp.setSecretEnc(encryptSecret(secret));
        }
        List<Diag> ds = f.diagnoses() == null ? diagnoses(fp.getId()) : cleanDiagnoses(f.diagnoses());
        if (f.operations() != null) replaceOperations(fp.getId(), cleanOperations(f.operations()));
        refreshSystem(fp, data, a, patients.get(a.patientId()), ds);
        pages.updateById(fp);
        if (f.diagnoses() != null) replaceDiagnoses(fp.getId(), ds);
    }

    private void applyCoder(FrontPage fp, AdmissionVO a, SaveForm f) {
        versionCheck(fp, f.baseVersion());
        Map<String, String> data = readData(fp);
        if (f.data() != null) for (String k : CODER_KEYS) if (f.data().containsKey(k)) put(data, k, f.data().get(k));
        List<Diag> ds = f.diagnoses() == null ? diagnoses(fp.getId()) : cleanDiagnoses(f.diagnoses());
        if (f.operations() != null) replaceOperations(fp.getId(), cleanOperations(f.operations()));
        // 编码审核期间费用、系统字段保持医生提交时的计算口径，只更新诊断与质控字段
        fp.setData(json.writeValueAsString(data));
        setMainDiag(fp, ds);
        pages.updateById(fp);
        if (f.diagnoses() != null) replaceDiagnoses(fp.getId(), ds);
    }

    private static void put(Map<String, String> m, String k, String v) {
        String t = v == null ? "" : v.trim();
        if (t.length() > MAX_VALUE) throw new BizException("error.validation", k);
        if (t.isEmpty()) m.remove(k); else m.put(k, t);
    }

    static List<Diag> cleanDiagnoses(List<Diag> in) {
        if (in.size() > MAX_ROWS) throw new BizException("error.validation", "diagnoses");
        List<Diag> out = new ArrayList<>();
        for (Diag d : in) {
            if (d == null || !KINDS.contains(d.kind())) throw new BizException("error.validation", "diagnoses.kind");
            String code = trim(d.code(), 32, "diagnoses.code"), name = trim(d.name(), 300, "diagnoses.name");
            String cond = trim(d.admitCondition(), 2, "diagnoses.admitCondition");
            if (code == null && name == null) continue;
            boolean discharge = MAIN.equals(d.kind()) || OTHER.equals(d.kind());
            out.add(new Diag(d.kind(), code, name, discharge ? cond : null));
        }
        out.sort(Comparator.comparingInt(d -> KINDS.indexOf(d.kind())));
        return out;
    }

    static List<Op> cleanOperations(List<Op> in) {
        if (in.size() > MAX_ROWS) throw new BizException("error.validation", "operations");
        List<Op> out = new ArrayList<>();
        for (Op o : in) {
            if (o == null) continue;
            String code = trim(o.code(), 32, "operations.code"), name = trim(o.name(), 300, "operations.name");
            if (code == null && name == null) continue;
            if (o.opLevel() != null && (o.opLevel() < 1 || o.opLevel() > 4)) throw new BizException("error.validation", "operations.opLevel");
            out.add(new Op(code, name, o.opDate(), o.opLevel(), trim(o.surgeon(), 50, "surgeon"), trim(o.assistant1(), 50, "assistant1"),
                    trim(o.assistant2(), 50, "assistant2"), trim(o.incision(), 2, "incision"), trim(o.healing(), 2, "healing"),
                    trim(o.anesthesia(), 4, "anesthesia"), trim(o.anesthetist(), 50, "anesthetist")));
        }
        return out;
    }

    private static String trim(String s, int max, String field) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        if (t.length() > max) throw new BizException("error.validation", field);
        return t;
    }

    /** 重新计算系统字段与费用，写回主表的冗余列。 */
    private void refreshSystem(FrontPage fp, Map<String, String> data, AdmissionVO a, Patient p, List<Diag> ds) {
        data.putAll(systemFields(a, p));
        data.putAll(fees(a.id()));
        data.values().removeIf(String::isEmpty);
        fp.setData(json.writeValueAsString(data));
        fp.setDeptId(a.deptId());
        fp.setDischargedAt(a.dischargedAt());
        fp.setTotalFee(new BigDecimal(data.getOrDefault("feeTotal", "0")));
        setMainDiag(fp, ds);
    }

    private static void setMainDiag(FrontPage fp, List<Diag> ds) {
        Diag m = ds.stream().filter(d -> MAIN.equals(d.kind())).findFirst().orElse(null);
        fp.setMainDiagCode(m == null ? null : m.code());
        fp.setMainDiagName(m == null ? null : m.name());
    }

    private void replaceDiagnoses(Long fpId, List<Diag> ds) {
        diags.delete(new LambdaQueryWrapper<FpDiagnosis>().eq(FpDiagnosis::getFrontPageId, fpId));
        int seq = 0;
        for (Diag d : ds) {
            FpDiagnosis x = new FpDiagnosis();
            x.setFrontPageId(fpId);
            x.setSeq(++seq);
            x.setKind(d.kind());
            x.setCode(d.code());
            x.setName(d.name());
            x.setAdmitCondition(d.admitCondition());
            diags.insert(x);
        }
    }

    private void replaceOperations(Long fpId, List<Op> os) {
        ops.delete(new LambdaQueryWrapper<FpOperation>().eq(FpOperation::getFrontPageId, fpId));
        int seq = 0;
        for (Op o : os) {
            FpOperation x = new FpOperation();
            x.setFrontPageId(fpId);
            x.setSeq(++seq);
            x.setCode(o.code());
            x.setName(o.name());
            x.setOpDate(o.opDate());
            x.setOpLevel(o.opLevel());
            x.setSurgeon(o.surgeon());
            x.setAssistant1(o.assistant1());
            x.setAssistant2(o.assistant2());
            x.setIncision(o.incision());
            x.setHealing(o.healing());
            x.setAnesthesia(o.anesthesia());
            x.setAnesthetist(o.anesthetist());
            ops.insert(x);
        }
    }

    List<Diag> diagnoses(Long fpId) {
        return diags.selectList(new LambdaQueryWrapper<FpDiagnosis>().eq(FpDiagnosis::getFrontPageId, fpId).orderByAsc(FpDiagnosis::getSeq))
                .stream().map(d -> new Diag(d.getKind(), d.getCode(), d.getName(), d.getAdmitCondition())).toList();
    }

    List<Op> operations(Long fpId) {
        return ops.selectList(new LambdaQueryWrapper<FpOperation>().eq(FpOperation::getFrontPageId, fpId).orderByAsc(FpOperation::getSeq))
                .stream().map(o -> new Op(o.getCode(), o.getName(), o.getOpDate(), o.getOpLevel(), o.getSurgeon(), o.getAssistant1(),
                        o.getAssistant2(), o.getIncision(), o.getHealing(), o.getAnesthesia(), o.getAnesthetist())).toList();
    }

    private void log(FrontPage fp, String action, String comment) {
        FpLog l = new FpLog();
        l.setFrontPageId(fp.getId());
        l.setAction(action);
        l.setStatusAfter(fp.getStatus());
        l.setOperatorName(CurrentUser.get().displayName());
        l.setComment(comment);
        logs.insert(l);
    }

    // ------------------------------------------------------------------ 带入

    /** 系统字段：本院、住院次数、病案号、患者基本信息、入出院时间与科室、住院天数。 */
    Map<String, String> systemFields(AdmissionVO a, Patient p) {
        Map<String, String> m = new HashMap<>();
        Institution inst = institution.get();
        m.put("orgName", inst == null ? "" : nz(inst.getName()));
        m.put("orgCode", inst == null ? "" : nz(inst.getCode()));
        m.put("admitTimes", String.valueOf(admissions.admitTimes(a.id())));
        m.put("recordNo", nz(p.getPatientNo()));
        m.put("admissionNo", nz(a.admissionNo()));
        m.put("name", nz(p.getName()));
        m.put("gender", nz(p.getGenderCode()));
        m.put("birthDate", p.getBirthDate() == null ? "" : p.getBirthDate().toString());
        LocalDateTime admitAt = a.wardInAt() != null ? a.wardInAt() : a.admittedAt();
        m.put("age", "");
        m.put("ageMonths", "");
        if (p.getBirthDate() != null && admitAt != null) {
            Period age = Period.between(p.getBirthDate(), admitAt.toLocalDate());
            m.put("age", String.valueOf(Math.max(age.getYears(), 0)));
            if (age.getYears() < 1) m.put("ageMonths", String.valueOf(Math.max(age.getMonths(), 0)));
        }
        m.put("admitTime", admitAt == null ? "" : admitAt.format(DT));
        m.put("dischargeTime", a.dischargedAt() == null ? "" : a.dischargedAt().format(DT));
        List<StayVO> stays = new ArrayList<>(admissions.stays(List.of(a.id())).getOrDefault(a.id(), List.of()));
        stays.sort(Comparator.comparing(StayVO::startAt, Comparator.nullsLast(Comparator.naturalOrder())));
        if (stays.isEmpty()) {
            m.put("admitDept", nz(a.deptName()));
            m.put("admitWard", nz(a.wardName()));
            m.put("transferDepts", "");
        } else {
            m.put("admitDept", nz(stays.getFirst().deptName()));
            m.put("admitWard", nz(stays.getFirst().wardName()));
            List<String> moves = new ArrayList<>();
            Long last = stays.getFirst().deptId();
            for (StayVO s : stays) if (!Objects.equals(s.deptId(), last)) { moves.add(s.deptName()); last = s.deptId(); }
            m.put("transferDepts", String.join("→", moves));
        }
        boolean out = a.dischargedAt() != null;
        StayVO lastStay = stays.isEmpty() ? null : stays.getLast();
        m.put("dischargeDept", out ? nz(lastStay == null ? a.deptName() : lastStay.deptName()) : "");
        m.put("dischargeWard", out ? nz(lastStay == null ? a.wardName() : lastStay.wardName()) : "");
        m.put("losDays", out && admitAt != null ? String.valueOf(losDays(admitAt, a.dischargedAt())) : "");
        return m;
    }

    /** 实际住院天数 = 出院日期 − 入院日期，当天入出院计 1 天。 */
    static long losDays(LocalDateTime in, LocalDateTime out) {
        return Math.max(1, ChronoUnit.DAYS.between(in.toLocalDate(), out.toLocalDate()));
    }

    /** 可带入的医生字段默认值。 */
    Map<String, String> defaults(AdmissionVO a, Patient p) {
        Map<String, String> m = new HashMap<>();
        m.put("payMethod", payMethod(p.getInsuranceType()));
        m.put("nationality", p.getNationalityCode());
        m.put("ethnicity", p.getEthnicityCode());
        m.put("idType", p.getIdTypeCode());
        m.put("occupation", p.getOccupationCode());
        m.put("marital", p.getMaritalCode());
        m.put("contactName", p.getContactName());
        m.put("contactRelation", p.getContactRelation());
        m.put("admitRoute", switch (nz(a.admitSource())) {
            case "EMERGENCY" -> "1"; case "OUTPATIENT" -> "2"; case "TRANSFER" -> "3"; case "" -> null; default -> "9";
        });
        List<Allergy> drugAllergies = patients.allergiesOf(p.getId()).stream().filter(x -> "DRUG".equals(x.getAllergenType())).toList();
        if (!drugAllergies.isEmpty()) {
            m.put("allergyFlag", "2");
            m.put("allergyDrugs", String.join("、", drugAllergies.stream().map(Allergy::getAllergenName).distinct().toList()));
        } else if ("NONE".equals(p.getAllergyStatus()) || "HAS".equals(p.getAllergyStatus())) {
            m.put("allergyFlag", "1");
        }
        String abo = p.getBloodAboCode();
        m.put("abo", abo != null && abo.matches("[1-5]") ? abo : "6");
        if (a.doctorId() != null) {
            String title = staff.get(a.doctorId()).getTitleCode();
            String key = switch (nz(title)) { case "231", "232" -> "chief"; case "233" -> "attending"; default -> "resident"; };
            m.put(key, a.doctorName());
        }
        if (a.deptId() != null) {
            Long dir = depts.get(a.deptId()).getDirectorId();
            if (dir != null) m.put("director", staff.get(dir).getName());
        }
        m.put("primaryNurse", a.nurseName());
        m.put("dischargeWay", a.dischargeWay());
        m.values().removeIf(Objects::isNull);
        return m;
    }

    static String payMethod(String insuranceType) {
        if (insuranceType == null || insuranceType.isBlank() || "SELF".equals(insuranceType)) return "7";
        return switch (insuranceType) { case "310" -> "1"; case "390" -> "2"; default -> "9"; };
    }

    private Map<String, String> defaultSecret(Long patientId) {
        SensitiveVO s = patients.plainForRecord(patientId);
        Map<String, String> m = new HashMap<>();
        if (s.idNo() != null) m.put("idNo", s.idNo());
        if (s.phone() != null) m.put("phone", s.phone());
        if (s.address() != null) m.put("currentAddress", s.address());
        if (s.contactPhone() != null) m.put("contactPhone", s.contactPhone());
        return m;
    }

    /** 门（急）诊诊断取入院登记的诊断；出院诊断取出院记录（死亡记录）中的诊断，没有时用入院诊断作主要诊断。编码按名称匹配编码库。 */
    List<Diag> defaultDiagnoses(AdmissionVO a) {
        List<Diag> out = new ArrayList<>();
        if (!blank(a.diagName())) out.add(new Diag(OUTPATIENT, codeFor(a.diagCode(), a.diagName()), a.diagName(), null));
        List<String> names = dischargeDiagnoses(a.id());
        if (names.isEmpty() && !blank(a.diagName())) names = List.of(a.diagName());
        for (int i = 0; i < names.size() && i < MAX_ROWS - 1; i++) {
            Icd hit = icd.findByName(Icd.DIAG, names.get(i));
            out.add(new Diag(i == 0 ? MAIN : OTHER, hit == null ? null : hit.getCode(), names.get(i), null));
        }
        return out;
    }

    /** 院内诊断的国家临床版映射（在当前编码库中存在才用），否则按名称匹配。 */
    private String codeFor(String internalCode, String name) {
        if (!blank(internalCode)) {
            CodeMap m = codeMaps.defaultMapping("DIAGNOSIS", internalCode, Icd.DIAG, LocalDate.now());
            if (m != null && icd.find(Icd.DIAG, List.of(m.getExternalCode())).containsKey(m.getExternalCode())) return m.getExternalCode();
        }
        Icd hit = icd.findByName(Icd.DIAG, name);
        return hit == null ? null : hit.getCode();
    }

    private List<String> dischargeDiagnoses(Long admissionId) {
        List<EmrDocument> list = docs.selectList(new LambdaQueryWrapper<EmrDocument>().eq(EmrDocument::getAdmissionId, admissionId)
                .in(EmrDocument::getDocType, "DISCHARGE_RECORD", "DEATH_RECORD").orderByDesc(EmrDocument::getUpdatedAt));
        for (EmrDocument d : list) {
            if (blank(d.getStructured())) continue;
            Map<String, Map<String, String>> s = json.readValue(d.getStructured(), new TypeReference<Map<String, Map<String, String>>>() {});
            Map<String, String> v = s.get("DEATH_RECORD".equals(d.getDocType()) ? "DEATH_DIAGNOSIS" : "DISCHARGE_DIAGNOSIS");
            List<String> names = splitDiagnoses(v == null ? null : v.get("text"));
            if (!names.isEmpty()) return names;
        }
        return List.of();
    }

    /** 拆分诊断文本："1.肺炎 2.高血压"、分行、分号分隔。 */
    static List<String> splitDiagnoses(String text) {
        if (text == null || text.isBlank()) return List.of();
        String t = NUMBERING.matcher(text).replaceAll("\n");
        List<String> out = new ArrayList<>();
        for (String s : t.split("[\\n；;]")) {
            String x = s.trim().replaceAll("^[，,、]+|[，,、。.]+$", "").trim();
            if (!x.isEmpty() && x.length() <= 300 && !out.contains(x)) out.add(x);
        }
        return out;
    }

    /** 首页费用：按 emr.fpFeeMap 把费用类别归入首页 24 项；抗菌药物费用按药品目录的抗菌药物级别计算。 */
    Map<String, String> fees(Long admissionId) {
        InpatientSettleService.FeeSummary s = settle.feeSummary(admissionId);
        Map<String, String> map = new HashMap<>();
        for (String pair : params.get("emr.fpFeeMap", "").split(",")) {
            String[] kv = pair.split(":");
            if (kv.length == 2 && FEE_ITEMS.contains(kv[1].trim())) map.put(kv[0].trim(), kv[1].trim());
        }
        Map<String, BigDecimal> items = new LinkedHashMap<>();
        for (String k : FEE_ITEMS) items.put(k, BigDecimal.ZERO);
        s.byCategory().forEach((cat, amt) -> items.merge(map.getOrDefault(cat, "F24"), amt, BigDecimal::add));
        BigDecimal abx = BigDecimal.ZERO;
        if (!s.drugs().isEmpty()) {
            Map<String, Drug> dm = drugs.mapByCodes(s.drugs().keySet());
            for (var e : s.drugs().entrySet()) {
                Drug d = dm.get(e.getKey());
                if (d != null && d.getAntibacterialLevel() != null && !"NONE".equals(d.getAntibacterialLevel())) abx = abx.add(e.getValue());
            }
        }
        Map<String, String> out = new HashMap<>();
        items.forEach((k, v) -> out.put(k, money(v)));
        out.put("F09a", money(BigDecimal.ZERO));
        out.put("F10a", money(BigDecimal.ZERO));
        out.put("F10b", money(s.byCategory().getOrDefault("SURGERY", BigDecimal.ZERO)));
        out.put("F13a", money(abx));
        out.put("feeTotal", money(s.total()));
        out.put("feeSelf", s.selfPay() == null ? "" : money(s.selfPay()));
        return out;
    }

    private static String money(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_UP).toPlainString(); }

    // ------------------------------------------------------------------ 校验

    private List<Issue> issues(FrontPage fp, AdmissionVO a, String stage) {
        List<Diag> ds = diagnoses(fp.getId());
        List<Op> os = operations(fp.getId());
        Map<String, Icd> dl = icd.find(Icd.DIAG, ds.stream().map(Diag::code).toList());
        Map<String, Icd> ol = icd.find(Icd.OP, os.stream().map(Op::code).toList());
        boolean drugAllergy = patients.allergiesOf(a.patientId()).stream().anyMatch(x -> "DRUG".equals(x.getAllergenType()));
        return validate(stage, readData(fp), readSecret(fp), ds, os, dl, ol, drugAllergy);
    }

    static List<Issue> validate(String stage, Map<String, String> d, Map<String, String> secret, List<Diag> ds, List<Op> os,
                                Map<String, Icd> diagLib, Map<String, Icd> opLib, boolean patientDrugAllergy) {
        List<Issue> out = new ArrayList<>();
        V v = new V(out);
        boolean coding = STAGE_CODE.equals(stage);
        // 必填
        for (String k : REQUIRED) if (blank(d.get(k))) v.err("required", k);
        for (String k : RECOMMENDED) if (blank(d.get(k))) v.warn("required", k);
        if ("CHN".equals(d.get("nationality")) && blank(d.get("ethnicity"))) v.err("required", "ethnicity");
        if (blank(secret.get("currentAddress"))) v.err("required", "currentAddress");
        if (blank(secret.get("idNo"))) v.warn("required", "idNo");
        if (blank(secret.get("phone"))) v.warn("required", "phone");
        if (blank(secret.get("contactPhone"))) v.warn("required", "contactPhone");
        // 日期
        LocalDateTime in = dt(d.get("admitTime")), out2 = dt(d.get("dischargeTime"));
        if (in != null && out2 != null && out2.isBefore(in)) v.err("dischargeBeforeAdmit", "dischargeTime");
        // 新生儿
        LocalDate birth = date(d.get("birthDate"));
        long ageDays = birth != null && in != null ? ChronoUnit.DAYS.between(birth, in.toLocalDate()) : -1;
        if (ageDays >= 0 && ageDays <= 28) {
            if (blank(d.get("newbornAdmitWeight"))) v.err("newbornWeight", "newbornAdmitWeight");
            if (blank(d.get("newbornBirthWeight"))) v.err("newbornWeight", "newbornBirthWeight");
        }
        boolean delivery = ds.stream().anyMatch(x -> isDischarge(x) && inRange(x.code(), "O80", "O84"));
        if (delivery && blank(d.get("newbornBirthWeight"))) v.warn("deliveryWeight", "newbornBirthWeight");
        for (String k : List.of("newbornBirthWeight", "newbornAdmitWeight")) {
            String w = d.get(k);
            if (!blank(w) && !(w.matches("\\d{3,4}") && Integer.parseInt(w) >= 100)) v.err("weightRange", k);
        }
        // 诊断
        List<Diag> mains = ds.stream().filter(x -> MAIN.equals(x.kind())).toList();
        if (mains.isEmpty()) v.err("mainDiagMissing", "diagnoses");
        if (mains.size() > 1) v.err("mainDiagMultiple", "diagnoses");
        if (ds.stream().noneMatch(x -> OUTPATIENT.equals(x.kind()))) v.err("required", "outpatientDiag");
        Set<String> seen = new HashSet<>();
        String gender = d.get("gender");
        for (Diag x : ds) {
            String label = x.name() == null ? nz(x.code()) : x.name();
            if (blank(x.name())) v.err("diagNameEmpty", "diagnoses", x.kind(), nz(x.code()));
            if (blank(x.code())) { v.err("diagCodeEmpty", "diagnoses", x.kind(), label); continue; }
            String c = x.code();
            if (isDischarge(x)) {
                if (blank(x.admitCondition())) v.err("diagCondition", "diagnoses", label);
                else if (!x.admitCondition().matches("[1-4]")) v.err("diagCondition", "diagnoses", label);
                if (!seen.add(c)) v.err("diagDuplicate", "diagnoses", c);
            }
            Icd lib = diagLib.get(c);
            if (lib == null) v.add(coding ? ERROR : WARN, "codeNotFound", "diagnoses", c, label);
            else if (lib.getStatus() == null || lib.getStatus() != 1) v.add(coding ? ERROR : WARN, "codeDisabled", "diagnoses", c, label);
            boolean morph = MORPH.matcher(c).matches();
            if (PATHOLOGY.equals(x.kind())) { if (!morph) v.err("pathologyCodeInvalid", "diagnoses", c); }
            else if (morph) v.err("morphNotDisease", "diagnoses", c);
            if (EXTERNAL.equals(x.kind()) && !isExternal(c)) v.err("externalCodeInvalid", "diagnoses", c);
            if (MAIN.equals(x.kind()) && isExternal(c)) v.err("mainDiagExternal", "diagnoses", c);
            String limit = lib != null && lib.getGenderLimit() != null ? lib.getGenderLimit() : diagGender(c);
            if (limit != null && ("1".equals(gender) || "2".equals(gender)) && !limit.equals(gender)) v.err("genderMismatch", "diagnoses", c, label);
        }
        List<Diag> discharge = ds.stream().filter(FrontPageService::isDischarge).filter(x -> x.code() != null).toList();
        if (discharge.stream().anyMatch(x -> x.code().startsWith("S") || x.code().startsWith("T"))
                && ds.stream().noneMatch(x -> EXTERNAL.equals(x.kind()) && !blank(x.code()))) v.err("externalRequired", "externalCause");
        if (discharge.stream().anyMatch(x -> inRange(x.code(), "C00", "D48"))
                && ds.stream().noneMatch(x -> PATHOLOGY.equals(x.kind()))) v.warn("pathologyRecommended", "pathology");
        if (ds.stream().anyMatch(x -> PATHOLOGY.equals(x.kind())) && blank(d.get("pathologyNo"))) v.warn("required", "pathologyNo");
        if (discharge.stream().anyMatch(x -> x.code().startsWith("S06"))
                && List.of("comaBeforeD", "comaBeforeH", "comaBeforeM", "comaAfterD", "comaAfterH", "comaAfterM").stream().allMatch(k -> blank(d.get(k))))
            v.warn("comaRecommended", "coma");
        // 过敏
        if ("2".equals(d.get("allergyFlag")) && blank(d.get("allergyDrugs"))) v.err("required", "allergyDrugs");
        if ("1".equals(d.get("allergyFlag")) && patientDrugAllergy) v.warn("allergyMismatch", "allergyFlag");
        // 离院
        String way = d.get("dischargeWay");
        if ("5".equals(way)) {
            if (blank(d.get("autopsy"))) v.err("required", "autopsy");
            if ("2".equals(d.get("readmit31"))) v.err("deathReadmit", "readmit31");
        } else if (!blank(d.get("autopsy"))) v.warn("autopsyNotDeath", "autopsy");
        if (("2".equals(way) || "3".equals(way)) && blank(d.get("receivingOrg"))) v.err("required", "receivingOrg");
        if ("2".equals(d.get("readmit31")) && blank(d.get("readmitPurpose"))) v.err("required", "readmitPurpose");
        // 手术
        for (int i = 0; i < os.size(); i++) {
            Op o = os.get(i);
            String seq = String.valueOf(i + 1);
            if (blank(o.code())) v.err("opCodeEmpty", "operations", seq);
            if (blank(o.name())) v.err("opNameEmpty", "operations", seq);
            if (o.opDate() == null) v.err("opDateRequired", "operations", seq);
            else if ((in != null && o.opDate().toLocalDate().isBefore(in.toLocalDate()))
                    || (out2 != null && o.opDate().toLocalDate().isAfter(out2.toLocalDate()))) v.err("opDateRange", "operations", seq);
            Icd lib = o.code() == null ? null : opLib.get(o.code());
            if (o.code() != null) {
                if (lib == null) v.add(coding ? ERROR : WARN, "codeNotFound", "operations", o.code(), nz(o.name()));
                else if (lib.getStatus() == null || lib.getStatus() != 1) v.add(coding ? ERROR : WARN, "codeDisabled", "operations", o.code(), nz(o.name()));
                String limit = lib != null && lib.getGenderLimit() != null ? lib.getGenderLimit() : opGender(o.code());
                if (limit != null && ("1".equals(gender) || "2".equals(gender)) && !limit.equals(gender))
                    v.err("genderMismatch", "operations", o.code(), nz(o.name()));
            }
            boolean surgery = (lib != null && "SURGERY".equals(lib.getOpType())) || o.opLevel() != null;
            if (surgery) {
                if (blank(o.surgeon())) v.err("opSurgeon", "operations", seq);
                if (o.opLevel() == null) v.err("opLevel", "operations", seq);
                if (blank(o.incision()) || blank(o.healing())) v.warn("opIncision", "operations", seq);
            }
            if (!blank(o.anesthesia()) && !"23".equals(o.anesthesia()) && blank(o.anesthetist())) v.err("opAnesthetist", "operations", seq);
        }
        // 费用
        BigDecimal sum = BigDecimal.ZERO;
        for (String k : FEE_ITEMS) sum = sum.add(dec(d.get(k)));
        if (sum.subtract(dec(d.get("feeTotal"))).abs().compareTo(new BigDecimal("0.01")) > 0) v.err("feeMismatch", "fees");
        return out;
    }

    private record V(List<Issue> out) {
        void add(String level, String key, String field, String... args) { out.add(new Issue(level, key, field, List.of(args))); }
        void err(String key, String field, String... args) { add(ERROR, key, field, args); }
        void warn(String key, String field, String... args) { add(WARN, key, field, args); }
    }

    private static boolean isDischarge(Diag x) { return MAIN.equals(x.kind()) || OTHER.equals(x.kind()); }

    static boolean isExternal(String c) { return c != null && !c.isEmpty() && "VWXY".indexOf(c.charAt(0)) >= 0; }

    /** 编码前三位（字母 + 两位数字）是否在 [from, to] 之间，如 C00~D48。 */
    static boolean inRange(String code, String from, String to) {
        if (code == null || code.length() < 3) return false;
        String k = code.substring(0, 3).toUpperCase();
        return k.compareTo(from) >= 0 && k.compareTo(to) <= 0;
    }

    /** 编码库未标注性别时的内置规则：妊娠分娩、女性生殖器官疾病限女性，男性生殖器官疾病限男性。 */
    static String diagGender(String c) {
        if (c == null || c.length() < 3 || !Character.isDigit(c.charAt(1)) || !Character.isDigit(c.charAt(2))) return null;
        if (c.charAt(0) == 'O' || inRange(c, "N70", "N98") || inRange(c, "C51", "C58") || inRange(c, "D25", "D28")) return "2";
        if (inRange(c, "N40", "N51") || inRange(c, "C60", "C63")) return "1";
        return null;
    }

    /** ICD-9-CM-3：60-64 男性生殖器官手术，65-75 女性生殖器官与产科手术。 */
    static String opGender(String c) {
        if (c == null || c.length() < 2 || !Character.isDigit(c.charAt(0)) || !Character.isDigit(c.charAt(1))) return null;
        int n = Integer.parseInt(c.substring(0, 2));
        if (n >= 65 && n <= 75) return "2";
        if (n >= 60 && n <= 64) return "1";
        return null;
    }

    private static LocalDateTime dt(String s) {
        try { return blank(s) ? null : LocalDateTime.parse(s, DT); } catch (RuntimeException e) { return null; }
    }

    private static LocalDate date(String s) {
        try { return blank(s) ? null : LocalDate.parse(s); } catch (RuntimeException e) { return null; }
    }

    private static BigDecimal dec(String s) {
        try { return blank(s) ? BigDecimal.ZERO : new BigDecimal(s); } catch (RuntimeException e) { return BigDecimal.ZERO; }
    }

    static boolean blank(String s) { return s == null || s.isBlank(); }
    private static String nz(String s) { return s == null ? "" : s; }

    // ------------------------------------------------------------------ 序列化

    Map<String, String> readData(FrontPage fp) {
        if (blank(fp.getData())) return new TreeMap<>();
        return new TreeMap<>(json.readValue(fp.getData(), new TypeReference<Map<String, String>>() {}));
    }

    Map<String, String> readSecret(FrontPage fp) {
        if (blank(fp.getSecretEnc())) return new TreeMap<>();
        return new TreeMap<>(json.readValue(crypto.decrypt(fp.getSecretEnc()), new TypeReference<Map<String, String>>() {}));
    }

    private String encryptSecret(Map<String, String> m) { return crypto.encrypt(json.writeValueAsString(new TreeMap<>(m))); }

    static Map<String, String> mask(Map<String, String> s) {
        Map<String, String> out = new LinkedHashMap<>();
        s.forEach((k, v) -> out.put(k, switch (k) {
            case "idNo" -> Masking.idNo(v);
            case "phone", "workPhone", "contactPhone" -> Masking.phone(v);
            default -> Masking.address(v);
        }));
        return out;
    }

    private PageVO vo(FrontPage fp, AdmissionVO a, boolean plain) {
        Map<String, String> secret = readSecret(fp);
        Snapshot snap = blank(fp.getDoctorSnapshot()) ? null : json.readValue(fp.getDoctorSnapshot(), Snapshot.class);
        List<LogRow> ls = logs.selectList(new LambdaQueryWrapper<FpLog>().eq(FpLog::getFrontPageId, fp.getId()).orderByAsc(FpLog::getCreatedAt))
                .stream().map(l -> new LogRow(l.getAction(), l.getStatusAfter(), l.getOperatorName(), l.getComment(), l.getCreatedAt())).toList();
        boolean arc = archive.archived(fp.getAdmissionId());
        boolean edit = !arc && canEdit(fp, a);
        return new PageVO(fp.getId(), fp.getAdmissionId(), a.admissionNo(), fp.getPatientId(), fp.getStatus(), fp.getVersion(), readData(fp),
                plain ? secret : mask(secret), plain, diagnoses(fp.getId()), operations(fp.getId()), snap, fp.getSubmittedName(), fp.getSubmittedAt(),
                fp.getCodedName(), fp.getCodedAt(), fp.getReturnReason(), edit, edit && DISCHARGED_ADMISSION.contains(a.status()), !arc && canCode(fp),
                a.status(), ls, arc);
    }
}
