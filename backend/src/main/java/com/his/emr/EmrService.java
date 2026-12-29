package com.his.emr;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import com.his.emr.EmrEntities.*;
import com.his.org.DeptService;
import com.his.org.StaffService;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 电子病历文书（EMR-01/02/03/04/05）。
 * <ul>
 *   <li>每次保存生成新版本（内容不变则不生成），版本只增不改，记录修改人——修改留痕</li>
 *   <li>提交后锁定，不能再改</li>
 *   <li>保存时带上打开时的版本号，别人已改过则拒绝（避免互相覆盖）</li>
 *   <li>每个版本有 HMAC-SM3 校验码（密钥在服务端），绕过系统直接改库会被发现</li>
 *   <li>结构化数据由服务端从文档提取；必填控件为空不能提交</li>
 *   <li>住院病历关联住院记录，按住院数据范围校验；草稿只有书写人能改</li>
 *   <li>上级医师审签：低于 emr.signMinTitle 的医师提交 emr.signDocTypes 中的文书后为"待审签"，
 *       同科室主治及以上医师审阅（可修改，留痕）后签名完成，或退回书写人修改</li>
 *   <li>已完成的文书修改：书写医师申请解锁 → 病案质控员审批 → 回到草稿；质控员也可直接质控退回（EMR-05）</li>
 *   <li>状态变化记入操作记录（emr_doc_log），内容变化记入版本</li>
 * </ul>
 */
@Service
public class EmrService {
    public static final Set<String> OPD_TYPES = Set.of("OUTPATIENT_RECORD", "PROGRESS_NOTE");
    /** 住院文书：入院记录、首次病程、日常病程、上级医师查房、转科记录、出院记录、死亡记录、知情同意书 */
    public static final List<String> IPD_TYPES = List.of("ADMISSION_RECORD", "FIRST_COURSE", "DAILY_COURSE", "WARD_ROUND",
            "TRANSFER_NOTE", "DISCHARGE_RECORD", "DEATH_RECORD", "CONSENT");
    /** 每次住院只能有一份的文书 */
    static final Set<String> SINGLE = Set.of("ADMISSION_RECORD", "FIRST_COURSE", "DISCHARGE_RECORD", "DEATH_RECORD");
    public static final Set<String> DOC_TYPES;
    static {
        Set<String> all = new LinkedHashSet<>(OPD_TYPES);
        all.addAll(IPD_TYPES);
        DOC_TYPES = Set.copyOf(all);
    }
    public static final String DRAFT = "DRAFT", PENDING_SIGN = "PENDING_SIGN", SUBMITTED = "SUBMITTED";
    /** 可书写住院病历的住院状态（待入科、已撤销的不能写） */
    static final Set<String> WRITABLE_ADMISSION = Set.of("IN_WARD", "TRANSFERRING", "DISCHARGED", "SETTLED");
    static final java.time.format.DateTimeFormatter RECORD_FMT = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    static final int MAX_CONTENT = 5_000_000;

    private final DocumentMapper docs;
    private final UnlockMapper unlocks;
    private final DocLogMapper logs;
    private final VersionMapper versions;
    private final TemplateMapper templates;
    private final PatientService patients;
    private final StaffService staff;
    private final DeptService depts;
    private final SmCrypto crypto;
    private final JsonMapper json;
    private final com.his.opd.RegistrationService registrations;
    private final com.his.ipd.AdmissionService admissions;
    private final com.his.system.service.ParamService params;
    private final ArchiveGuard archive;

    private final com.his.integrity.SealService seals;

    public EmrService(DocumentMapper docs, UnlockMapper unlocks, DocLogMapper logs, VersionMapper versions, TemplateMapper templates,
                      PatientService patients, StaffService staff, DeptService depts, SmCrypto crypto, JsonMapper json,
                      com.his.opd.RegistrationService registrations, com.his.ipd.AdmissionService admissions,
                      com.his.system.service.ParamService params, ArchiveGuard archive,
                      com.his.integrity.SealService seals) {
        this.seals = seals;
        this.docs = docs; this.unlocks = unlocks; this.logs = logs; this.versions = versions; this.templates = templates; this.patients = patients;
        this.staff = staff; this.depts = depts; this.crypto = crypto; this.json = json;
        this.registrations = registrations; this.admissions = admissions; this.params = params; this.archive = archive;
    }

    // ------------------------------------------------------------------ DTO

    public record DocRow(Long id, String docType, String title, String status, int versionNo, String authorName,
                         LocalDateTime createdAt, LocalDateTime updatedAt, LocalDateTime submittedAt, Long visitId,
                         Long admissionId, LocalDateTime recordAt, String authorTitle, String signerName, String signerTitle,
                         LocalDateTime signedAt, String signComment, String returnType, String returnedByName,
                         LocalDateTime returnedAt, boolean mine, boolean canSign) {}
    public record DocDetail(Long id, Long patientId, String docType, String title, String status, int versionNo, String content,
                            Map<String, StructuredExtractor.Value> structured, String authorName, LocalDateTime updatedAt,
                            LocalDateTime submittedAt, boolean intact, Long visitId, Long admissionId, LocalDateTime recordAt,
                            String authorTitle, String signerName, String signerTitle, LocalDateTime signedAt, String signComment,
                            String returnType, String returnedByName, LocalDateTime returnedAt,
                            boolean mine, boolean canEdit, boolean canSign, boolean needsSign,
                            UnlockBrief unlockRequest, boolean canRequestUnlock, boolean canQc, boolean archived) {}
    /** 文书当前待审批的解锁申请 */
    public record UnlockBrief(Long id, String reason, String requestedName, LocalDateTime createdAt) {}
    public record UnlockForm(String reason) {}
    public record UnlockRow(Long id, Long documentId, Long patientId, String patientName, Long admissionId, String admissionNo,
                            Long deptId, String deptName, String deptNameEn, String docType, String docTitle, String reason,
                            String status, String requestedName, LocalDateTime createdAt, String handledName,
                            LocalDateTime handledAt, String handleComment) {}
    public record LogRow(String action, int versionNo, String statusAfter, String operatorName, String comment, LocalDateTime createdAt) {}
    /** 病历质控查询结果 */
    public record QcRow(DocRow doc, Long patientId, String patientName, String patientNo, String admissionNo, String deptName,
                        String deptNameEn, String bedNo, boolean unlockPending) {}
    /** 待我审签：文书 + 患者与床位 */
    public record PendingRow(DocRow doc, Long patientId, String patientName, String admissionNo, String bedNo, String wardName,
                             String wardNameEn) {}
    public record VersionRow(int versionNo, String changeType, String editorName, LocalDateTime createdAt, boolean intact) {}
    public record VersionDetail(int versionNo, String changeType, String editorName, LocalDateTime createdAt, String content,
                                Map<String, StructuredExtractor.Value> structured, boolean intact) {}
    public record CreateForm(Long patientId, String docType, String title, Long templateId, String content, Long visitId,
                             Long admissionId) {}
    public record ReturnForm(String comment) {}
    public record SaveForm(Integer baseVersion, String title, String content) {}

    // ------------------------------------------------------------------ 文书

    public List<DocRow> list(Long patientId) {
        return docs.selectList(new LambdaQueryWrapper<EmrDocument>()
                        .select(EmrDocument.class, f -> !f.getColumn().equals("content") && !f.getColumn().equals("structured"))
                        .eq(EmrDocument::getPatientId, patientId).orderByDesc(EmrDocument::getCreatedAt))
                .stream().map(this::row).toList();
    }

    /** 本次住院的病历文书（按住院数据范围校验），按记录时间排序。 */
    public List<DocRow> listByAdmission(Long admissionId) {
        admissions.orderContext(admissionId);
        return docs.selectList(new LambdaQueryWrapper<EmrDocument>()
                        .select(EmrDocument.class, f -> !f.getColumn().equals("content") && !f.getColumn().equals("structured"))
                        .eq(EmrDocument::getAdmissionId, admissionId))
                .stream().sorted(Comparator.comparing((EmrDocument d) -> IPD_TYPES.indexOf(d.getDocType()) == 0 ? 0 : 1)
                        .thenComparing(d -> d.getRecordAt() == null ? d.getCreatedAt() : d.getRecordAt()))
                .map(this::row).toList();
    }

    /** 待我审签：本科室、他人书写、状态为待审签，且我的职称够审签。 */
    public List<PendingRow> pendingSign() {
        Signer me = signer();
        if (me == null || !me.qualified()) return List.of();
        List<EmrDocument> list = docs.selectList(new LambdaQueryWrapper<EmrDocument>()
                .select(EmrDocument.class, f -> !f.getColumn().equals("content") && !f.getColumn().equals("structured"))
                .eq(EmrDocument::getStatus, PENDING_SIGN).eq(EmrDocument::getDeptId, me.deptId())
                .ne(EmrDocument::getAuthorId, me.userId()).orderByAsc(EmrDocument::getSubmittedAt));
        Map<Long, com.his.ipd.AdmissionService.AdmissionVO> adm = new HashMap<>();
        admissions.views(list.stream().map(EmrDocument::getAdmissionId).filter(Objects::nonNull).distinct().toList())
                .forEach(a -> adm.put(a.id(), a));
        return list.stream().map(d -> {
            var a = adm.get(d.getAdmissionId());
            return new PendingRow(row(d), d.getPatientId(), a == null ? patients.get(d.getPatientId()).getName() : a.patientName(),
                    a == null ? null : a.admissionNo(), a == null ? null : a.bedNo(), a == null ? null : a.wardName(),
                    a == null ? null : a.wardNameEn());
        }).toList();
    }

    private DocRow row(EmrDocument d) {
        Long me = CurrentUser.get().userId();
        return new DocRow(d.getId(), d.getDocType(), d.getTitle(), d.getStatus(), d.getVersionNo(),
                d.getAuthorName(), d.getCreatedAt(), d.getUpdatedAt(), d.getSubmittedAt(), d.getVisitId(), d.getAdmissionId(),
                d.getRecordAt(), d.getAuthorTitle(), d.getSignerName(), d.getSignerTitle(), d.getSignedAt(), d.getSignComment(),
                d.getReturnType(), d.getReturnedByName(), d.getReturnedAt(), me.equals(d.getAuthorId()), canSign(d, signer()));
    }

    /** 各就诊的门诊病历状态：有已提交的为 SUBMITTED，只有草稿为 DRAFT，没有不出现在结果里。 */
    public java.util.Map<Long, String> statusByVisit(java.util.Collection<Long> visitIds) {
        java.util.Map<Long, String> m = new java.util.HashMap<>();
        if (visitIds == null || visitIds.isEmpty()) return m;
        docs.selectList(new LambdaQueryWrapper<EmrDocument>().select(EmrDocument::getVisitId, EmrDocument::getStatus)
                        .in(EmrDocument::getVisitId, visitIds))
                .forEach(d -> m.merge(d.getVisitId(), d.getStatus(), (a, b) -> SUBMITTED.equals(a) || SUBMITTED.equals(b) ? SUBMITTED : a));
        return m;
    }

    private EmrDocument doc(Long id) {
        EmrDocument d = docs.selectById(id);
        if (d == null) throw BizException.notFound("emrDocument");
        return d;
    }

    public DocDetail get(Long id) {
        EmrDocument d = doc(id);
        if (d.getAdmissionId() != null) admissions.orderContext(d.getAdmissionId());   // 住院病历按数据范围校验
        return detail(d);
    }

    private DocDetail detail(EmrDocument d) {
        Signer s = signer();
        SessionUser u = CurrentUser.get();
        boolean mine = u.userId().equals(d.getAuthorId());
        EmrUnlockRequest pending = pendingUnlock(d.getId());
        boolean arc = archive.archived(d.getAdmissionId());
        UnlockBrief ub = pending == null ? null : new UnlockBrief(pending.getId(), pending.getReason(), pending.getRequestedName(), pending.getCreatedAt());
        return new DocDetail(d.getId(), d.getPatientId(), d.getDocType(), d.getTitle(), d.getStatus(), d.getVersionNo(), d.getContent(),
                parseStructured(d.getStructured()), d.getAuthorName(), d.getUpdatedAt(), d.getSubmittedAt(),
                hash(d.getId(), d.getVersionNo(), d.getPatientId(), d.getContent()).equals(d.getContentHash()),
                d.getVisitId(), d.getAdmissionId(), d.getRecordAt(), d.getAuthorTitle(), d.getSignerName(), d.getSignerTitle(),
                d.getSignedAt(), d.getSignComment(), d.getReturnType(), d.getReturnedByName(), d.getReturnedAt(),
                mine, !arc && mine && DRAFT.equals(d.getStatus()), !arc && canSign(d, s), needsSign(d.getDocType(), d.getAuthorTitle()),
                ub, !arc && mine && SUBMITTED.equals(d.getStatus()) && pending == null && u.has("emr:write"),
                !arc && u.has("emr:qc") && (SUBMITTED.equals(d.getStatus()) || PENDING_SIGN.equals(d.getStatus())), arc);
    }

    @Transactional
    public DocDetail create(CreateForm f) {
        if (f.patientId() == null) throw new BizException("error.validation", "patientId");
        patients.get(f.patientId());   // 患者必须存在（不存在抛 404）
        // 关联的就诊必须是这个患者的
        if (f.visitId() != null && !f.patientId().equals(registrations.view(f.visitId()).patientId()))
            throw new BizException("error.validation", "visitId");
        if (!DOC_TYPES.contains(f.docType())) throw new BizException("error.validation", "docType");
        boolean ipd = IPD_TYPES.contains(f.docType());
        Long deptId;
        if (ipd) {
            // 住院文书必须关联本患者的住院记录，且在数据范围内、未撤销
            if (f.admissionId() == null) throw new BizException("emr.admissionRequired");
            var ctx = admissions.orderContext(f.admissionId());
            if (!f.patientId().equals(ctx.patientId())) throw new BizException("error.validation", "admissionId");
            if (!WRITABLE_ADMISSION.contains(ctx.status())) throw new BizException("emr.admissionNotWritable");
            archive.check(f.admissionId());
            if (SINGLE.contains(f.docType()) && docs.selectCount(new LambdaQueryWrapper<EmrDocument>()
                    .eq(EmrDocument::getAdmissionId, f.admissionId()).eq(EmrDocument::getDocType, f.docType())) > 0)
                throw new BizException("emr.singleExists");
            deptId = ctx.deptId();
        } else {
            if (f.admissionId() != null) throw new BizException("error.validation", "admissionId");
            deptId = myDeptId();
        }
        String title = title(f.title());
        StructuredExtractor.Result r = check(f.content());
        SessionUser u = CurrentUser.get();
        EmrDocument d = new EmrDocument();
        d.setPatientId(f.patientId());
        d.setVisitId(f.visitId());
        d.setAdmissionId(ipd ? f.admissionId() : null);
        d.setDeptId(deptId);
        d.setAuthorTitle(u.staffId() == null ? null : staff.get(u.staffId()).getTitleCode());
        d.setRecordAt(recordAt(r, LocalDateTime.now()));
        d.setDocType(f.docType());
        d.setTitle(title);
        d.setTemplateId(f.templateId());
        d.setStatus(DRAFT);
        d.setVersionNo(1);
        d.setContent(f.content());
        d.setStructured(json.writeValueAsString(r.values()));
        d.setAuthorId(u.userId());
        d.setAuthorName(u.displayName());
        d.setId(IdWorker.getId());   // 先取 ID：校验码包含文书 ID，一次插入
        d.setContentHash(hash(d.getId(), 1, d.getPatientId(), d.getContent()));
        docs.insert(d);
        addVersion(d, "CREATE", u);
        log(d, "CREATE", null);
        return get(d.getId());
    }

    /** 保存：书写人保存草稿；待审签时审签医师可修改（版本记为 REVIEW，留痕）。 */
    @Transactional
    public DocDetail save(Long id, SaveForm f) {
        EmrDocument d = doc(id);
        boolean review = PENDING_SIGN.equals(d.getStatus());
        if (review && CurrentUser.get().userId().equals(d.getAuthorId())) throw new BizException(HttpStatus.CONFLICT, "emr.pendingLocked");
        if (review) { requireSigner(d); versionCheck(d, f.baseVersion()); } else d = lockedCheck(id, f.baseVersion());
        StructuredExtractor.Result r = check(f.content());
        String title = f.title() == null ? d.getTitle() : title(f.title());
        if (f.content().equals(d.getContent()) && title.equals(d.getTitle())) return get(id);   // 没有变化，不产生新版本
        apply(d, f.content(), title, r);
        addVersion(d, review ? "REVIEW" : "SAVE", CurrentUser.get());
        return get(id);
    }

    /** 提交：保存最后内容；须审签的进入"待审签"，否则锁定。必填项未填写则拒绝。 */
    @Transactional
    public DocDetail submit(Long id, SaveForm f) {
        EmrDocument d = lockedCheck(id, f.baseVersion());
        StructuredExtractor.Result r = check(f.content());
        if (!r.missingRequired().isEmpty()) throw new BizException("emr.requiredMissing", String.join("、", r.missingRequired()));
        SessionUser u = CurrentUser.get();
        apply(d, f.content(), f.title() == null ? d.getTitle() : title(f.title()), r);
        d.setStatus(needsSign(d.getDocType(), d.getAuthorTitle()) ? PENDING_SIGN : SUBMITTED);
        d.setSubmittedBy(u.userId());
        d.setSubmittedAt(LocalDateTime.now());
        if (d.getFirstSubmittedAt() == null) d.setFirstSubmittedAt(d.getSubmittedAt());
        if (SUBMITTED.equals(d.getStatus())) clearReturn(d);   // 待审签时保留退回意见，供审签医师参考
        docs.updateById(d);
        addVersion(d, "SUBMIT", u);
        if (SUBMITTED.equals(d.getStatus())) seals.seal(com.his.integrity.SealService.EMR_DOC, id);
        log(d, "SUBMIT", null);
        return get(id);
    }

    /** 审签：保存审签医师最后的内容（含签名控件）并锁定。 */
    @Transactional
    public DocDetail sign(Long id, SaveForm f) {
        EmrDocument d = doc(id);
        if (!PENDING_SIGN.equals(d.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.notPendingSign");
        Signer s = requireSigner(d);
        versionCheck(d, f.baseVersion());
        StructuredExtractor.Result r = check(f.content());
        if (!r.missingRequired().isEmpty()) throw new BizException("emr.requiredMissing", String.join("、", r.missingRequired()));
        apply(d, f.content(), f.title() == null ? d.getTitle() : title(f.title()), r);
        d.setStatus(SUBMITTED);
        d.setSignerId(s.userId());
        d.setSignerName(s.name());
        d.setSignerTitle(s.titleCode());
        d.setSignedAt(LocalDateTime.now());
        clearReturn(d);
        docs.updateById(d);
        addVersion(d, "SIGN", CurrentUser.get());
        seals.seal(com.his.integrity.SealService.EMR_DOC, id);
        log(d, "SIGN", null);
        return get(id);
    }

    /** 审签退回：回到草稿，书写人按意见修改后重新提交。 */
    @Transactional
    public DocDetail returnSign(Long id, ReturnForm f) {
        EmrDocument d = doc(id);
        if (!PENDING_SIGN.equals(d.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.notPendingSign");
        requireSigner(d);
        String c = f == null || f.comment() == null ? "" : f.comment().trim();
        if (c.isEmpty()) throw new BizException("emr.returnCommentRequired");
        if (c.length() > 500) throw new BizException("error.validation", "comment");
        toDraft(d, "SIGN", c);
        docs.updateById(d);
        log(d, "SIGN_RETURN", c);
        return get(id);
    }

    // ------------------------------------------------------------------ 解锁申请与质控退回（EMR-05）

    private static String comment(String v, String requiredKey) {
        String c = v == null ? "" : v.trim();
        if (c.isEmpty()) throw new BizException(requiredKey);
        if (c.length() > 500) throw new BizException("error.validation", "comment");
        return c;
    }

    /** 回到草稿：清除审签信息（修改后须重新审签），记下退回方式与意见。 */
    private void toDraft(EmrDocument d, String type, String comment) {
        d.setStatus(DRAFT);
        d.setSignerId(null); d.setSignerName(null); d.setSignerTitle(null); d.setSignedAt(null);
        d.setSignComment(comment);
        d.setReturnType(type);
        d.setReturnedByName(CurrentUser.get().displayName());
        d.setReturnedAt(LocalDateTime.now());
    }

    private static void clearReturn(EmrDocument d) {
        d.setSignComment(null); d.setReturnType(null); d.setReturnedByName(null); d.setReturnedAt(null);
    }

    private EmrUnlockRequest pendingUnlock(Long docId) {
        return unlocks.selectOne(new LambdaQueryWrapper<EmrUnlockRequest>().eq(EmrUnlockRequest::getDocumentId, docId)
                .eq(EmrUnlockRequest::getStatus, EmrUnlockRequest.PENDING).last("LIMIT 1"));
    }

    /** 书写医师申请解锁已完成的文书（写明原因），由病案质控员审批。 */
    @Transactional
    public DocDetail requestUnlock(Long id, UnlockForm f) {
        EmrDocument d = doc(id);
        if (d.getAdmissionId() != null) admissions.orderContext(d.getAdmissionId());
        SessionUser u = CurrentUser.get();
        archive.check(d.getAdmissionId());
        if (!u.userId().equals(d.getAuthorId())) throw new BizException(HttpStatus.FORBIDDEN, "emr.unlockNotAuthor");
        if (!SUBMITTED.equals(d.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.unlockNotSubmitted");
        if (pendingUnlock(id) != null) throw new BizException(HttpStatus.CONFLICT, "emr.unlockPendingExists");
        String reason = comment(f == null ? null : f.reason(), "emr.unlockReasonRequired");
        EmrUnlockRequest r = new EmrUnlockRequest();
        r.setDocumentId(id);
        r.setPatientId(d.getPatientId());
        r.setAdmissionId(d.getAdmissionId());
        r.setDeptId(d.getDeptId());
        r.setDocType(d.getDocType());
        r.setDocTitle(d.getTitle());
        r.setReason(reason);
        r.setStatus(EmrUnlockRequest.PENDING);
        r.setRequestedBy(u.userId());
        r.setRequestedName(u.displayName());
        unlocks.insert(r);
        log(d, "UNLOCK_REQUEST", reason);
        return get(id);
    }

    private EmrUnlockRequest pendingRequest(Long reqId) {
        EmrUnlockRequest r = unlocks.selectById(reqId);
        if (r == null) throw BizException.notFound("emrUnlock");
        if (!EmrUnlockRequest.PENDING.equals(r.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.unlockNotPending");
        return r;
    }

    private void close(EmrUnlockRequest r, String status, String comment) {
        SessionUser u = CurrentUser.get();
        r.setStatus(status);
        r.setHandledBy(u.userId());
        r.setHandledName(u.displayName());
        r.setHandledAt(LocalDateTime.now());
        r.setHandleComment(comment);
        unlocks.updateById(r);
    }

    /** 申请人撤回待审批的解锁申请。 */
    @Transactional
    public void cancelUnlock(Long reqId) {
        EmrUnlockRequest r = pendingRequest(reqId);
        if (!CurrentUser.get().userId().equals(r.getRequestedBy())) throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden");
        close(r, EmrUnlockRequest.CANCELLED, null);
        log(doc(r.getDocumentId()), "UNLOCK_CANCEL", null);
    }

    /** 质控员批准解锁：文书回到草稿，书写医师修改后重新提交（须审签的重新审签）。 */
    @Transactional
    public void approveUnlock(Long reqId, ReturnForm f) {
        EmrUnlockRequest r = pendingRequest(reqId);
        if (CurrentUser.get().userId().equals(r.getRequestedBy())) throw new BizException(HttpStatus.FORBIDDEN, "emr.unlockOwn");
        String c = f == null || f.comment() == null || f.comment().isBlank() ? null : comment(f.comment(), "error.validation");
        EmrDocument d = doc(r.getDocumentId());
        archive.check(d.getAdmissionId());
        if (!SUBMITTED.equals(d.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.unlockNotSubmitted");
        close(r, EmrUnlockRequest.APPROVED, c);
        seals.voidSeal(com.his.integrity.SealService.EMR_DOC, d.getId(), "UNLOCK");
        toDraft(d, "UNLOCK", r.getReason());
        docs.updateById(d);
        log(d, "UNLOCK_APPROVE", c);
    }

    @Transactional
    public void rejectUnlock(Long reqId, ReturnForm f) {
        EmrUnlockRequest r = pendingRequest(reqId);
        if (CurrentUser.get().userId().equals(r.getRequestedBy())) throw new BizException(HttpStatus.FORBIDDEN, "emr.unlockOwn");
        String c = comment(f == null ? null : f.comment(), "emr.rejectCommentRequired");
        close(r, EmrUnlockRequest.REJECTED, c);
        log(doc(r.getDocumentId()), "UNLOCK_REJECT", c);
    }

    /** 质控退回：已完成或待审签的文书退回书写医师修改（写明问题）；待审批的解锁申请一并关闭。 */
    @Transactional
    public DocDetail qcReturn(Long id, ReturnForm f) {
        EmrDocument d = doc(id);
        archive.check(d.getAdmissionId());
        if (!SUBMITTED.equals(d.getStatus()) && !PENDING_SIGN.equals(d.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.qcNotReturnable");
        String c = comment(f == null ? null : f.comment(), "emr.returnCommentRequired");
        EmrUnlockRequest pending = pendingUnlock(id);
        if (pending != null) close(pending, EmrUnlockRequest.APPROVED, c);
        seals.voidSeal(com.his.integrity.SealService.EMR_DOC, id, "QC_RETURN");
        toDraft(d, "QC", c);
        docs.updateById(d);
        log(d, "QC_RETURN", c);
        return get(id);
    }

    /** 解锁申请：质控员看全部（status 为空 = 全部），医师看自己的（mine）。 */
    public List<UnlockRow> unlockRequests(String status, boolean mine) {
        SessionUser u = CurrentUser.get();
        if (!mine && !u.has("emr:qc")) throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden");
        LambdaQueryWrapper<EmrUnlockRequest> w = new LambdaQueryWrapper<EmrUnlockRequest>().orderByDesc(EmrUnlockRequest::getCreatedAt);
        if (status != null && !status.isBlank()) w.eq(EmrUnlockRequest::getStatus, status);
        if (mine) w.eq(EmrUnlockRequest::getRequestedBy, u.userId());
        w.last("LIMIT 300");
        List<EmrUnlockRequest> list = unlocks.selectList(w);
        Map<Long, com.his.ipd.AdmissionService.AdmissionVO> adm = admissionMap(list.stream().map(EmrUnlockRequest::getAdmissionId).toList());
        Map<Long, com.his.org.Dept> dept = new HashMap<>();
        return list.stream().map(r -> {
            var a = adm.get(r.getAdmissionId());
            var dp = deptOf(dept, r.getDeptId());
            return new UnlockRow(r.getId(), r.getDocumentId(), r.getPatientId(), a != null ? a.patientName() : patients.get(r.getPatientId()).getName(),
                    r.getAdmissionId(), a == null ? null : a.admissionNo(), r.getDeptId(), dp == null ? null : dp.getName(),
                    dp == null ? null : dp.getNameEn(), r.getDocType(), r.getDocTitle(), r.getReason(), r.getStatus(), r.getRequestedName(),
                    r.getCreatedAt(), r.getHandledName(), r.getHandledAt(), r.getHandleComment());
        }).toList();
    }

    private Map<Long, com.his.ipd.AdmissionService.AdmissionVO> admissionMap(Collection<Long> ids) {
        Map<Long, com.his.ipd.AdmissionService.AdmissionVO> m = new HashMap<>();
        List<Long> x = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (!x.isEmpty()) admissions.views(x).forEach(a -> m.put(a.id(), a));
        return m;
    }

    private com.his.org.Dept deptOf(Map<Long, com.his.org.Dept> cache, Long id) {
        if (id == null) return null;
        return cache.computeIfAbsent(id, k -> { try { return depts.get(k); } catch (RuntimeException e) { return null; } });
    }

    /** 病历质控查询：关键字（住院号 / 姓名 / 病历号）、科室、文书类型、状态、记录日期、门诊 / 住院。 */
    public com.his.common.api.PageResult<QcRow> qcSearch(com.his.common.api.PageQuery q, String keyword, Long deptId, String docType,
                                                         String status, String scope, java.time.LocalDate from, java.time.LocalDate to) {
        LambdaQueryWrapper<EmrDocument> w = new LambdaQueryWrapper<EmrDocument>()
                .select(EmrDocument.class, f -> !f.getColumn().equals("content") && !f.getColumn().equals("structured"));
        String k = keyword == null ? "" : keyword.trim();
        if (!k.isEmpty()) {
            var ctx = admissions.orderContextByNo(k);   // 不是住院号时为 null
            Long admId = ctx == null ? null : ctx.id();
            if (admId != null) w.eq(EmrDocument::getAdmissionId, admId);
            else {
                com.his.common.api.PageQuery pq = new com.his.common.api.PageQuery();
                pq.setSize(50);
                List<Long> pids = patients.search(pq, k).records().stream().map(p -> p.id()).toList();
                if (pids.isEmpty()) return new com.his.common.api.PageResult<>(0, (int) q.getPage(), (int) q.getSize(), List.of());
                w.in(EmrDocument::getPatientId, pids);
            }
        }
        if (deptId != null) w.eq(EmrDocument::getDeptId, deptId);
        if (docType != null && !docType.isBlank()) w.eq(EmrDocument::getDocType, docType);
        if (status != null && !status.isBlank()) {
            if ("UNLOCK_PENDING".equals(status))
                w.inSql(EmrDocument::getId, "SELECT document_id FROM emr_unlock_request WHERE status = 'PENDING' AND deleted = 0");
            else if ("RETURNED".equals(status)) w.eq(EmrDocument::getStatus, DRAFT).isNotNull(EmrDocument::getReturnType);
            else w.eq(EmrDocument::getStatus, status);
        }
        if ("IPD".equals(scope)) w.isNotNull(EmrDocument::getAdmissionId);
        else if ("OPD".equals(scope)) w.isNull(EmrDocument::getAdmissionId);
        if (from != null) w.ge(EmrDocument::getRecordAt, from.atStartOfDay());
        if (to != null) w.lt(EmrDocument::getRecordAt, to.plusDays(1).atStartOfDay());
        w.orderByDesc(EmrDocument::getRecordAt);
        var page = docs.selectPage(q.toPage(), w);
        List<EmrDocument> list = page.getRecords();
        Map<Long, com.his.ipd.AdmissionService.AdmissionVO> adm = admissionMap(list.stream().map(EmrDocument::getAdmissionId).toList());
        Map<Long, com.his.org.Dept> dept = new HashMap<>();
        Set<Long> pendingDocs = new HashSet<>();
        if (!list.isEmpty()) unlocks.selectList(new LambdaQueryWrapper<EmrUnlockRequest>().select(EmrUnlockRequest::getDocumentId)
                        .eq(EmrUnlockRequest::getStatus, EmrUnlockRequest.PENDING).in(EmrUnlockRequest::getDocumentId, list.stream().map(EmrDocument::getId).toList()))
                .forEach(r -> pendingDocs.add(r.getDocumentId()));
        Map<Long, com.his.patient.Patient> pat = new HashMap<>();
        List<QcRow> rows = list.stream().map(d -> {
            var a = adm.get(d.getAdmissionId());
            var dp = deptOf(dept, d.getDeptId());
            var p = pat.computeIfAbsent(d.getPatientId(), patients::get);
            return new QcRow(row(d), d.getPatientId(), p.getName(), p.getPatientNo(), a == null ? null : a.admissionNo(),
                    dp == null ? null : dp.getName(), dp == null ? null : dp.getNameEn(), a == null ? null : a.bedNo(), pendingDocs.contains(d.getId()));
        }).toList();
        return com.his.common.api.PageResult.of(page, rows);
    }

    /** 操作记录（时间顺序）。 */
    public List<LogRow> logs(Long id) {
        EmrDocument d = doc(id);
        if (d.getAdmissionId() != null) admissions.orderContext(d.getAdmissionId());
        return logs.selectList(new LambdaQueryWrapper<EmrDocLog>().eq(EmrDocLog::getDocumentId, id).orderByAsc(EmrDocLog::getCreatedAt))
                .stream().map(l -> new LogRow(l.getAction(), l.getVersionNo(), l.getStatusAfter(), l.getOperatorName(), l.getComment(), l.getCreatedAt()))
                .toList();
    }

    private void log(EmrDocument d, String action, String comment) {
        SessionUser u = CurrentUser.get();
        EmrDocLog l = new EmrDocLog();
        l.setDocumentId(d.getId());
        l.setAction(action);
        l.setVersionNo(d.getVersionNo());
        l.setStatusAfter(d.getStatus());
        l.setOperatorId(u.userId());
        l.setOperatorName(u.displayName());
        l.setComment(comment);
        logs.insert(l);
    }

    /** 删除从未提交过的草稿（只限书写人）。 */
    @Transactional
    public void deleteDraft(Long id) {
        EmrDocument d = lockedCheck(id, null, true);
        if (d.getSubmittedAt() != null) throw new BizException("emr.wasSubmitted");
        docs.deleteById(d.getId());
    }

    public List<VersionRow> versions(Long id) {
        EmrDocument d = doc(id);
        return versions.selectList(new LambdaQueryWrapper<EmrDocumentVersion>().eq(EmrDocumentVersion::getDocumentId, id)
                        .orderByDesc(EmrDocumentVersion::getVersionNo))
                .stream().map(v -> new VersionRow(v.getVersionNo(), v.getChangeType(), v.getEditorName(), v.getCreatedAt(),
                        hash(id, v.getVersionNo(), d.getPatientId(), v.getContent()).equals(v.getContentHash()))).toList();
    }

    public VersionDetail version(Long id, int no) {
        EmrDocument d = doc(id);
        EmrDocumentVersion v = versions.selectOne(new LambdaQueryWrapper<EmrDocumentVersion>()
                .eq(EmrDocumentVersion::getDocumentId, id).eq(EmrDocumentVersion::getVersionNo, no));
        if (v == null) throw BizException.notFound("emrVersion");
        return new VersionDetail(v.getVersionNo(), v.getChangeType(), v.getEditorName(), v.getCreatedAt(), v.getContent(),
                parseStructured(v.getStructured()), hash(id, no, d.getPatientId(), v.getContent()).equals(v.getContentHash()));
    }

    private EmrDocument lockedCheck(Long id, Integer baseVersion) { return lockedCheck(id, baseVersion, false); }

    /** 草稿才能改，且只有书写人能改。 */
    private EmrDocument lockedCheck(Long id, Integer baseVersion, boolean skipVersion) {
        EmrDocument d = doc(id);
        if (d.getAdmissionId() != null) admissions.orderContext(d.getAdmissionId());
        archive.check(d.getAdmissionId());
        if (!DRAFT.equals(d.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.locked");
        if (!CurrentUser.get().userId().equals(d.getAuthorId())) throw new BizException(HttpStatus.FORBIDDEN, "emr.notAuthor");
        if (!skipVersion) versionCheck(d, baseVersion);
        return d;
    }

    private static void versionCheck(EmrDocument d, Integer baseVersion) {
        if (baseVersion == null || baseVersion != d.getVersionNo().intValue())
            throw new BizException(HttpStatus.CONFLICT, "emr.versionConflict", d.getVersionNo());
    }

    // ------------------------------------------------------------------ 审签

    /** 当前医师：职称、科室；职称达到 emr.signMinTitle 为 qualified。 */
    record Signer(Long userId, String name, String titleCode, Long deptId, boolean qualified) {}

    /** 职称等级：主任 4 / 副主任 3 / 主治 2 / 住院 1，其他 0。 */
    static int rank(String titleCode) {
        if (titleCode == null) return 0;
        return switch (titleCode) { case "231" -> 4; case "232" -> 3; case "233" -> 2; case "234" -> 1; default -> 0; };
    }

    private Signer signer() {
        SessionUser u = CurrentUser.get();
        if (u.staffId() == null) return null;
        var st = staff.get(u.staffId());
        boolean ok = "DOCTOR".equals(st.getStaffType()) && rank(st.getTitleCode()) >= rank(params.get("emr.signMinTitle", "233"));
        return new Signer(u.userId(), u.displayName(), st.getTitleCode(), st.getDeptId(), ok);
    }

    Set<String> signTypes() {
        Set<String> out = new LinkedHashSet<>();
        for (String x : params.get("emr.signDocTypes", "").split(",")) if (!x.isBlank()) out.add(x.trim());
        return out;
    }

    /** 该类型文书由该职称医师书写时是否须审签。 */
    boolean needsSign(String docType, String authorTitle) {
        return IPD_TYPES.contains(docType) && signTypes().contains(docType) && rank(authorTitle) < rank(params.get("emr.signMinTitle", "233"));
    }

    private boolean canSign(EmrDocument d, Signer s) {
        return s != null && s.qualified() && PENDING_SIGN.equals(d.getStatus()) && !s.userId().equals(d.getAuthorId())
                && Objects.equals(s.deptId(), d.getDeptId());
    }

    private Signer requireSigner(EmrDocument d) {
        if (d.getAdmissionId() != null) admissions.orderContext(d.getAdmissionId());
        archive.check(d.getAdmissionId());
        Signer s = signer();
        if (s == null || !s.qualified()) throw new BizException(HttpStatus.FORBIDDEN, "emr.signTitleRequired");
        if (s.userId().equals(d.getAuthorId())) throw new BizException(HttpStatus.FORBIDDEN, "emr.signOwn");
        if (!Objects.equals(s.deptId(), d.getDeptId())) throw new BizException(HttpStatus.FORBIDDEN, "emr.signOtherDept");
        return s;
    }

    /** 记录时间：取文书中"记录时间"控件（yyyy-MM-dd HH:mm），没有或格式不对时用默认值。 */
    private static LocalDateTime recordAt(StructuredExtractor.Result r, LocalDateTime def) {
        var v = r.values().get("RECORD_TIME");
        if (v == null || v.text() == null || v.text().isBlank()) return def;
        try { return LocalDateTime.parse(v.text().trim(), RECORD_FMT); } catch (RuntimeException e) { return def; }
    }

    private void apply(EmrDocument d, String content, String title, StructuredExtractor.Result r) {
        d.setVersionNo(d.getVersionNo() + 1);
        d.setContent(content);
        d.setTitle(title);
        d.setStructured(json.writeValueAsString(r.values()));
        d.setContentHash(hash(d.getId(), d.getVersionNo(), d.getPatientId(), content));
        d.setRecordAt(recordAt(r, d.getRecordAt() == null ? d.getCreatedAt() : d.getRecordAt()));
        docs.updateById(d);
    }

    private void addVersion(EmrDocument d, String type, SessionUser u) {
        EmrDocumentVersion v = new EmrDocumentVersion();
        v.setDocumentId(d.getId());
        v.setVersionNo(d.getVersionNo());
        v.setChangeType(type);
        v.setContent(d.getContent());
        v.setStructured(d.getStructured());
        v.setContentHash(d.getContentHash());
        v.setEditorName(u.displayName());
        versions.insert(v);
    }

    private StructuredExtractor.Result check(String content) {
        if (content == null || content.isBlank()) throw new BizException("error.validation", "content");
        if (content.length() > MAX_CONTENT) throw new BizException("emr.tooLarge");
        return StructuredExtractor.extract(json, content);
    }

    private static String title(String t) {
        if (t == null || t.isBlank() || t.length() > 100) throw new BizException("error.validation", "title");
        return t.trim();
    }

    /** 校验码覆盖文书 ID、版本号、患者，防止把一份病历的内容挪到另一份上。 */
    static String hash(SmCrypto crypto, Long id, int versionNo, Long patientId, String content) {
        return crypto.mac(id + "|" + versionNo + "|" + patientId + "|" + content);
    }

    String hash(Long id, int versionNo, Long patientId, String content) {
        return hash(crypto, id, versionNo, patientId, content);
    }

    @SuppressWarnings("unchecked")
    private Map<String, StructuredExtractor.Value> parseStructured(String s) {
        if (s == null || s.isBlank()) return Map.of();
        Map<String, StructuredExtractor.Value> out = new LinkedHashMap<>();
        Map<String, Map<String, String>> raw = json.readValue(s, LinkedHashMap.class);
        raw.forEach((k, v) -> out.put(k, new StructuredExtractor.Value(v.get("text"), v.get("code"), v.get("type"))));
        return out;
    }

    // ------------------------------------------------------------------ 模板

    public record TemplateRow(Long id, String docType, String name, String scope, boolean mine) {}
    public record TemplateForm(String docType, String name, String scope, String content) {}

    private Long myDeptId() {
        Long staffId = CurrentUser.get().staffId();
        return staffId == null ? null : staff.get(staffId).getDeptId();
    }

    /** 书写上下文：当前医生及其科室（填病历页眉"科室"、签名）。 */
    public record Context(String doctorName, Long deptId, String deptName, String deptNameEn, boolean canEditShared,
                          String titleCode, boolean canSign, Set<String> signDocTypes, List<String> ipdTypes) {}

    public Context context() {
        SessionUser u = CurrentUser.get();
        Long dept = myDeptId();
        var d = dept == null ? null : depts.get(dept);
        Signer s = signer();
        return new Context(u.displayName(), dept, d == null ? null : d.getName(), d == null ? null : d.getNameEn(), u.has("emr:template"),
                s == null ? null : s.titleCode(), s != null && s.qualified(), signTypes(), IPD_TYPES);
    }

    /** 可用模板：全院 + 本科室 + 本人。 */
    public List<TemplateRow> templates(String docType) {
        SessionUser u = CurrentUser.get();
        Long dept = myDeptId();
        return templates.selectList(new LambdaQueryWrapper<EmrTemplate>()
                        .select(EmrTemplate.class, f -> !f.getColumn().equals("content"))
                        .eq(EmrTemplate::getStatus, 1).eq(docType != null && !docType.isBlank(), EmrTemplate::getDocType, docType)
                        .and(w -> {
                            w.eq(EmrTemplate::getScope, "HOSPITAL");
                            if (dept != null) w.or(x -> x.eq(EmrTemplate::getScope, "DEPT").eq(EmrTemplate::getDeptId, dept));
                            w.or(x -> x.eq(EmrTemplate::getScope, "PERSONAL").eq(EmrTemplate::getOwnerUserId, u.userId()));
                        })
                        .orderByAsc(EmrTemplate::getScope).orderByAsc(EmrTemplate::getName))
                .stream().map(t -> new TemplateRow(t.getId(), t.getDocType(), t.getName(), t.getScope(), u.userId().equals(t.getOwnerUserId()))).toList();
    }

    public EmrTemplate template(Long id) {
        EmrTemplate t = templates.selectById(id);
        if (t == null || t.getStatus() != 1) throw BizException.notFound("emrTemplate");
        return t;
    }

    @Transactional
    public TemplateRow saveTemplate(Long id, TemplateForm f) {
        SessionUser u = CurrentUser.get();
        if (!DOC_TYPES.contains(f.docType())) throw new BizException("error.validation", "docType");
        if (!Set.of("HOSPITAL", "DEPT", "PERSONAL").contains(f.scope())) throw new BizException("error.validation", "scope");
        if (!"PERSONAL".equals(f.scope()) && !u.has("emr:template")) throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden");
        check(f.content());
        EmrTemplate t;
        if (id == null) {
            t = new EmrTemplate();
            t.setStatus(1);
        } else {
            t = template(id);
            // 个人模板只能本人改；共享模板需要维护权限
            if ("PERSONAL".equals(t.getScope()) ? !u.userId().equals(t.getOwnerUserId()) : !u.has("emr:template"))
                throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden");
        }
        t.setDocType(f.docType());
        t.setName(title(f.name()));
        t.setScope(f.scope());
        t.setDeptId("DEPT".equals(f.scope()) ? Optional.ofNullable(myDeptId()).orElseThrow(() -> new BizException("emr.noDept")) : null);
        t.setOwnerUserId(u.userId());
        t.setContent(f.content());
        if (id == null) templates.insert(t); else templates.updateById(t);
        return new TemplateRow(t.getId(), t.getDocType(), t.getName(), t.getScope(), true);
    }
}
