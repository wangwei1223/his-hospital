package com.his.emr;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.emr.CaseEntities.*;
import com.his.emr.EmrEntities.*;
import com.his.ipd.AdmissionService;
import com.his.ipd.AdmissionService.AdmissionVO;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
import com.his.system.service.UserService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 终末质控（EMR-09）与病案归档（EMR-10）。
 * <ul>
 *   <li>出院病历由病案质控员评审：按评分标准扣分（每处扣分 × 处数，单项封顶），100 分起扣；甲 ≥ emr.qcGradeA、乙 ≥ emr.qcGradeB，否则丙；
 *       有单项否决问题直接为丙</li>
 *   <li>开始评审时自动检查：书写时限（超时完成不需整改、超时未完成需整改）、内容缺项、缺入院记录 / 首次病程 / 出院（死亡）记录、
 *       未审签、未提交的文书、病案首页未提交或校验错误；质控员可删改、补充</li>
 *   <li>需整改的问题"退回整改"：关联的已完成文书质控退回为草稿，首页问题把首页退回医生；责任医师修改提交后逐条标记已整改，
 *       全部标记后为"整改完成待复审"；质控员复核（通过 / 不通过）后可再次退回或评审通过</li>
 *   <li>初评分数在第一次作出结论（通过或退回）时冻结；当前（终评）分数不计已复核整改的问题</li>
 *   <li>归档条件：终末质控通过、病案首页编码审核通过、文书全部完成、没有待审批的解锁申请。归档后文书、首页、质控只读；
 *       调阅须登记目的；需要修改时撤销归档（写明原因）</li>
 * </ul>
 */
@Service
public class EmrCaseService {
    public static final String NONE = "NONE", SCORING = "SCORING", RETURNED = "RETURNED", RECTIFIED = "RECTIFIED", PASSED = "PASSED",
            ARCHIVED = ArchiveGuard.ARCHIVED;
    public static final List<String> STATUSES = List.of(NONE, SCORING, RETURNED, RECTIFIED, PASSED, ARCHIVED);
    public static final String FIX_NONE = "NONE", FIX_PENDING = "PENDING", FIX_FIXED = "FIXED", FIX_VERIFIED = "VERIFIED";
    public static final String AUTO = "AUTO", MANUAL = "MANUAL";
    public static final List<String> CATEGORIES = List.of("FRONT_PAGE", "ADMISSION", "COURSE", "DISCHARGE", "CONSENT", "GENERAL");
    static final Set<String> DISCHARGED = Set.of("DISCHARGED", "SETTLED");
    static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final ScoreItemMapper items;
    private final CaseMapper cases;
    private final CaseDefectMapper defects;
    private final CaseLogMapper logs;
    private final ArchiveAccessMapper access;
    private final DocumentMapper docs;
    private final UnlockMapper unlocks;
    private final EmrService emr;
    private final EmrQcService qc;
    private final FrontPageService frontPages;
    private final AdmissionService admissions;
    private final DeptService depts;
    private final UserService users;
    private final ParamService params;

    public EmrCaseService(ScoreItemMapper items, CaseMapper cases, CaseDefectMapper defects, CaseLogMapper logs, ArchiveAccessMapper access,
                          DocumentMapper docs, UnlockMapper unlocks, EmrService emr, EmrQcService qc, FrontPageService frontPages,
                          AdmissionService admissions, DeptService depts, UserService users, ParamService params) {
        this.items = items; this.cases = cases; this.defects = defects; this.logs = logs; this.access = access; this.docs = docs;
        this.unlocks = unlocks; this.emr = emr; this.qc = qc; this.frontPages = frontPages; this.admissions = admissions;
        this.depts = depts; this.users = users; this.params = params;
    }

    // ------------------------------------------------------------------ DTO

    public record ItemRow(Long id, String code, String category, String content, String contentEn, BigDecimal points, BigDecimal maxPoints,
                          boolean veto, String autoKey, String docType, boolean builtin, boolean enabled, int sortNo) {}
    public record ItemForm(String code, String category, String content, String contentEn, BigDecimal points, BigDecimal maxPoints,
                           Boolean veto, String docType, Boolean enabled, Integer sortNo) {}
    public record DefectRow(Long id, int round, Long itemId, String itemCode, String category, String content, String contentEn,
                            BigDecimal points, BigDecimal maxPoints, boolean veto, int qty, BigDecimal deduct, String source, Long documentId,
                            String docType, String docTitle, String note, String fixStatus, String responsibleName, String fixedNote,
                            String fixedName, LocalDateTime fixedAt, String verifiedName, LocalDateTime verifiedAt, String verifyComment,
                            boolean mine, boolean canFix) {}
    public record DefectForm(Long itemId, Integer qty, Long documentId, String note, Boolean fixRequired) {}
    public record LogRow(String action, String statusAfter, int round, String operatorName, String comment, LocalDateTime createdAt) {}
    public record DocBrief(Long id, String docType, String title, String status, String authorName, LocalDateTime recordAt) {}
    public record CaseVO(Long id, Long admissionId, String admissionNo, Long patientId, String patientName, String patientNo, String genderCode,
                         String age, String deptName, String deptNameEn, String doctorName, String doctorNameEn, LocalDateTime wardInAt,
                         LocalDateTime dischargedAt, int days, String admissionStatus, String status, int round, BigDecimal score, String grade,
                         boolean veto, BigDecimal firstScore, String firstGrade, int returnCount, String remark, String reviewerName,
                         LocalDateTime reviewedAt, LocalDateTime passedAt, LocalDateTime archivedAt, String archivedName,
                         String fpStatus, String mainDiagCode, String mainDiagName, LocalDate archiveDue, boolean archiveOverdue,
                         List<DocBrief> documents, List<DefectRow> defects, List<LogRow> logs, List<String> blockers,
                         boolean canReview, boolean canArchive, boolean canUnarchive, int gradeA, int gradeB) {}
    public record WorkRow(Long admissionId, String admissionNo, Long patientId, String patientName, String patientNo, String genderCode,
                          String age, String deptName, String deptNameEn, String doctorName, String doctorNameEn, LocalDateTime dischargedAt,
                          int days, String admissionStatus, Long caseId, String status, int round, BigDecimal score, String grade,
                          BigDecimal firstScore, String firstGrade, int pendingFix, String fpStatus, String mainDiagCode, String mainDiagName,
                          LocalDate archiveDue, boolean archiveOverdue, String reviewerName, LocalDateTime reviewedAt,
                          LocalDateTime archivedAt, String archivedName, List<String> blockers) {}
    public record Worklist(List<WorkRow> rows, Map<String, Integer> counts) {}
    public record CommentForm(String comment) {}
    public record AccessForm(String purpose, String remark) {}
    public record AccessRow(Long id, Long admissionId, String admissionNo, Long patientId, String patientName, String userName,
                            String purpose, String remark, LocalDateTime createdAt) {}
    public record MineRow(Long defectId, Long caseId, Long admissionId, String admissionNo, Long patientId, String patientName,
                          LocalDateTime dischargedAt, String itemCode, String category, String content, String contentEn, String note,
                          Long documentId, String docType, String docTitle, String verifyComment, LocalDateTime returnedAt) {}
    public record StatRow(Long deptId, String deptName, String deptNameEn, int discharged, int reviewed, BigDecimal avgFirst,
                          int firstA, int firstB, int firstC, int passed, BigDecimal avgFinal, int finalA, int finalB, int finalC,
                          int returned, int archived, int archivedOnTime) {}
    public record Stats(LocalDate from, LocalDate to, List<StatRow> rows, StatRow total) {}

    // 计算输入（与数据库解耦，便于单元测试）
    record Line(Long itemId, BigDecimal points, BigDecimal maxPoints, int qty, boolean veto, String fixStatus) {}
    record Score(BigDecimal score, String grade, boolean veto) {}

    // ------------------------------------------------------------------ 计分

    /** 100 分起扣：同一评分项的扣分合计不超过该项封顶；excludeVerified 时不计已复核整改的问题（终评）。 */
    static Score score(List<Line> lines, boolean excludeVerified, int gradeA, int gradeB) {
        Map<Long, BigDecimal> byItem = new HashMap<>();
        Map<Long, BigDecimal> caps = new HashMap<>();
        boolean veto = false;
        for (Line l : lines) {
            if (excludeVerified && FIX_VERIFIED.equals(l.fixStatus())) continue;
            if (l.veto()) veto = true;
            byItem.merge(l.itemId(), l.points().multiply(BigDecimal.valueOf(Math.max(1, l.qty()))), BigDecimal::add);
            if (l.maxPoints() != null) caps.put(l.itemId(), l.maxPoints());
        }
        BigDecimal total = BigDecimal.ZERO;
        for (var e : byItem.entrySet()) {
            BigDecimal cap = caps.get(e.getKey());
            total = total.add(cap != null && e.getValue().compareTo(cap) > 0 ? cap : e.getValue());
        }
        BigDecimal s = HUNDRED.subtract(total).max(BigDecimal.ZERO).setScale(1, RoundingMode.HALF_UP);
        return new Score(s, grade(s, veto, gradeA, gradeB), veto);
    }

    static String grade(BigDecimal score, boolean veto, int gradeA, int gradeB) {
        if (veto) return "C";
        if (score.compareTo(BigDecimal.valueOf(gradeA)) >= 0) return "A";
        if (score.compareTo(BigDecimal.valueOf(gradeB)) >= 0) return "B";
        return "C";
    }

    private Score scoreOf(EmrCase c, boolean excludeVerified) {
        List<Line> ls = defectsOf(c.getId()).stream().map(d -> new Line(d.getItemId(), d.getPoints(), d.getMaxPoints(), d.getQty(),
                Integer.valueOf(1).equals(d.getVeto()), d.getFixStatus())).toList();
        return score(ls, excludeVerified, params.getInt("emr.qcGradeA", 90), params.getInt("emr.qcGradeB", 75));
    }

    /** 重新计算当前（终评）分数并保存。 */
    private void rescore(EmrCase c) {
        Score s = scoreOf(c, true);
        c.setScore(s.score());
        c.setGrade(s.grade());
    }

    /** 第一次作出结论时冻结初评（计入全部问题）。 */
    private void freezeFirst(EmrCase c) {
        if (c.getFirstScore() != null) return;
        Score s = scoreOf(c, false);
        c.setFirstScore(s.score());
        c.setFirstGrade(s.grade());
    }

    // ------------------------------------------------------------------ 评分标准

    public List<ItemRow> items(boolean enabledOnly) {
        return items.selectList(new LambdaQueryWrapper<ScoreItem>().eq(enabledOnly, ScoreItem::getEnabled, 1)
                .orderByAsc(ScoreItem::getSortNo).orderByAsc(ScoreItem::getCode)).stream().map(EmrCaseService::itemRow).toList();
    }

    private static ItemRow itemRow(ScoreItem i) {
        return new ItemRow(i.getId(), i.getCode(), i.getCategory(), i.getContent(), i.getContentEn(), i.getPoints(), i.getMaxPoints(),
                Integer.valueOf(1).equals(i.getVeto()), i.getAutoKey(), i.getDocType(), Integer.valueOf(1).equals(i.getBuiltin()),
                Integer.valueOf(1).equals(i.getEnabled()), i.getSortNo() == null ? 0 : i.getSortNo());
    }

    /** 新增或修改评分项。预置项的编码、类别、自动检查来源不能改。已评审的病案保留当时的扣分（快照）。 */
    @Transactional
    public ItemRow saveItem(Long id, ItemForm f) {
        if (f == null) throw new BizException("error.validation", "body");
        ScoreItem i;
        if (id == null) {
            String code = f.code() == null ? "" : f.code().trim().toUpperCase();
            if (!code.matches("[A-Z0-9_]{1,20}")) throw new BizException("error.validation", "code");
            if (items.selectCount(new LambdaQueryWrapper<ScoreItem>().eq(ScoreItem::getCode, code)) > 0)
                throw new BizException(HttpStatus.CONFLICT, "emr.fqc.itemDuplicate", code);
            if (!CATEGORIES.contains(f.category())) throw new BizException("error.validation", "category");
            i = new ScoreItem();
            i.setCode(code);
            i.setCategory(f.category());
            i.setBuiltin(0);
            i.setEnabled(1);
        } else {
            i = items.selectById(id);
            if (i == null) throw BizException.notFound("emrScoreItem");
            if (!Integer.valueOf(1).equals(i.getBuiltin()) && f.category() != null) {
                if (!CATEGORIES.contains(f.category())) throw new BizException("error.validation", "category");
                i.setCategory(f.category());
            }
        }
        String content = f.content() == null ? "" : f.content().trim();
        if (content.isEmpty() || content.length() > 200) throw new BizException("error.validation", "content");
        i.setContent(content);
        String en = f.contentEn() == null ? null : f.contentEn().trim();
        if (en != null && en.length() > 300) throw new BizException("error.validation", "contentEn");
        i.setContentEn(en == null || en.isEmpty() ? null : en);
        boolean veto = Boolean.TRUE.equals(f.veto());
        BigDecimal pts = f.points() == null ? BigDecimal.ZERO : f.points();
        if (pts.signum() < 0 || pts.compareTo(HUNDRED) > 0 || (!veto && pts.signum() == 0)) throw new BizException("error.validation", "points");
        if (f.maxPoints() != null && (f.maxPoints().compareTo(pts) < 0 || f.maxPoints().compareTo(HUNDRED) > 0))
            throw new BizException("error.validation", "maxPoints");
        i.setPoints(pts.setScale(1, RoundingMode.HALF_UP));
        i.setMaxPoints(f.maxPoints() == null ? null : f.maxPoints().setScale(1, RoundingMode.HALF_UP));
        i.setVeto(veto ? 1 : 0);
        if (f.docType() != null) {
            if (!f.docType().isBlank() && !EmrService.IPD_TYPES.contains(f.docType())) throw new BizException("error.validation", "docType");
            i.setDocType(f.docType().isBlank() ? null : f.docType());
        }
        if (f.enabled() != null) i.setEnabled(f.enabled() ? 1 : 0);
        if (f.sortNo() != null) i.setSortNo(f.sortNo());
        else if (i.getSortNo() == null) i.setSortNo(999);
        if (id == null) items.insert(i);
        else if (items.updateById(i) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        return itemRow(items.selectById(i.getId()));
    }

    // ------------------------------------------------------------------ 工作单

    /** 出院病历（默认近 30 天）及终末质控、首页、归档状态。archive=true 时附归档阻碍项。 */
    public Worklist worklist(LocalDate from, LocalDate to, Long deptId, String keyword, String status) {
        LocalDate t = to == null ? LocalDate.now() : to;
        LocalDate f = from == null ? t.minusDays(30) : from;
        List<AdmissionVO> list = admissions.discharged(f, t, deptId, keyword);
        List<WorkRow> all = rows(list);
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String s : STATUSES) counts.put(s, 0);
        all.forEach(r -> counts.merge(r.status(), 1, Integer::sum));
        List<WorkRow> rows = status == null || status.isBlank() ? all : all.stream().filter(r -> r.status().equals(status)).toList();
        return new Worklist(rows, counts);
    }

    /** 已归档病案检索：出院日期、科室、住院号 / 姓名 / 病案号、主要诊断（编码或名称）、等级。最多 500 条。 */
    public List<WorkRow> archived(LocalDate from, LocalDate to, Long deptId, String keyword, String diagnosis, String grade) {
        Set<Long> byKw = keyword == null || keyword.isBlank() ? null : admissions.idsByKeyword(keyword);
        Set<Long> byDiag = frontPages.admissionsByDiagnosis(diagnosis);
        if ((byKw != null && byKw.isEmpty()) || (byDiag != null && byDiag.isEmpty())) return List.of();
        LambdaQueryWrapper<EmrCase> w = new LambdaQueryWrapper<EmrCase>().eq(EmrCase::getStatus, ARCHIVED)
                .eq(deptId != null, EmrCase::getDeptId, deptId)
                .eq(grade != null && !grade.isBlank(), EmrCase::getGrade, grade)
                .ge(from != null, EmrCase::getDischargedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, EmrCase::getDischargedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(EmrCase::getDischargedAt);
        if (byKw != null) w.in(EmrCase::getAdmissionId, byKw);
        if (byDiag != null) w.in(EmrCase::getAdmissionId, byDiag);
        List<Long> ids = cases.selectList(w.select(EmrCase::getAdmissionId).last("LIMIT 500")).stream().map(EmrCase::getAdmissionId).toList();
        List<AdmissionVO> list = new ArrayList<>(admissions.views(ids));
        list.sort(Comparator.comparing(AdmissionVO::dischargedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return rows(list);
    }

    private List<WorkRow> rows(List<AdmissionVO> list) {
        if (list.isEmpty()) return List.of();
        List<Long> ids = list.stream().map(AdmissionVO::id).toList();
        Map<Long, EmrCase> cm = new HashMap<>();
        cases.selectList(new LambdaQueryWrapper<EmrCase>().in(EmrCase::getAdmissionId, ids)).forEach(c -> cm.put(c.getAdmissionId(), c));
        Map<Long, Integer> pending = new HashMap<>();
        if (!cm.isEmpty())
            defects.selectList(new LambdaQueryWrapper<CaseDefect>().select(CaseDefect::getCaseId)
                            .in(CaseDefect::getCaseId, cm.values().stream().map(EmrCase::getId).toList())
                            .in(CaseDefect::getFixStatus, FIX_PENDING, FIX_FIXED))
                    .forEach(d -> pending.merge(d.getCaseId(), 1, Integer::sum));
        Map<Long, FrontPageService.Brief> fps = frontPages.briefs(ids);
        Map<Long, Integer> unfinished = unfinishedDocs(ids);
        Set<Long> unlocking = pendingUnlocks(ids);
        int days = params.getInt("emr.archiveDays", 7);
        List<WorkRow> out = new ArrayList<>();
        for (AdmissionVO a : list) {
            EmrCase c = cm.get(a.id());
            var fp = fps.get(a.id());
            String st = c == null ? NONE : c.getStatus();
            LocalDate due = a.dischargedAt() == null ? null : a.dischargedAt().toLocalDate().plusDays(days);
            boolean overdue = !ARCHIVED.equals(st) && due != null && LocalDate.now().isAfter(due);
            out.add(new WorkRow(a.id(), a.admissionNo(), a.patientId(), a.patientName(), a.patientNo(), a.genderCode(), a.age(),
                    a.deptName(), a.deptNameEn(), a.doctorName(), a.doctorNameEn(), a.dischargedAt(), a.days(), a.status(),
                    c == null ? null : c.getId(), st, c == null ? 0 : c.getReviewRound(), c == null ? null : c.getScore(),
                    c == null ? null : c.getGrade(), c == null ? null : c.getFirstScore(), c == null ? null : c.getFirstGrade(),
                    c == null ? 0 : pending.getOrDefault(c.getId(), 0), fp == null ? FrontPageService.NONE : fp.status(),
                    fp == null ? null : fp.mainDiagCode(), fp == null ? null : fp.mainDiagName(), due, overdue,
                    c == null ? null : c.getReviewerName(), c == null ? null : c.getReviewedAt(),
                    c == null ? null : c.getArchivedAt(), c == null ? null : c.getArchivedName(),
                    blockers(st, fp == null ? FrontPageService.NONE : fp.status(), unfinished.getOrDefault(a.id(), 0), unlocking.contains(a.id()))));
        }
        return out;
    }

    /** 归档阻碍项：QC_NOT_PASSED 终末质控未通过 / FP_NOT_CODED 首页未编码审核 / DOCS_UNFINISHED 有未完成的文书 / UNLOCK_PENDING 有待审批的解锁申请。 */
    static List<String> blockers(String caseStatus, String fpStatus, int unfinishedDocs, boolean unlockPending) {
        if (ARCHIVED.equals(caseStatus)) return List.of();
        List<String> out = new ArrayList<>();
        if (!PASSED.equals(caseStatus)) out.add("QC_NOT_PASSED");
        if (!FrontPageService.CODED.equals(fpStatus)) out.add("FP_NOT_CODED");
        if (unfinishedDocs > 0) out.add("DOCS_UNFINISHED");
        if (unlockPending) out.add("UNLOCK_PENDING");
        return out;
    }

    private Map<Long, Integer> unfinishedDocs(Collection<Long> admissionIds) {
        Map<Long, Integer> out = new HashMap<>();
        if (admissionIds.isEmpty()) return out;
        docs.selectList(new LambdaQueryWrapper<EmrDocument>().select(EmrDocument::getAdmissionId)
                        .in(EmrDocument::getAdmissionId, admissionIds).in(EmrDocument::getStatus, EmrService.DRAFT, EmrService.PENDING_SIGN))
                .forEach(d -> out.merge(d.getAdmissionId(), 1, Integer::sum));
        return out;
    }

    private Set<Long> pendingUnlocks(Collection<Long> admissionIds) {
        Set<Long> out = new HashSet<>();
        if (admissionIds.isEmpty()) return out;
        unlocks.selectList(new LambdaQueryWrapper<EmrUnlockRequest>().select(EmrUnlockRequest::getAdmissionId)
                        .in(EmrUnlockRequest::getAdmissionId, admissionIds).eq(EmrUnlockRequest::getStatus, EmrUnlockRequest.PENDING))
                .forEach(u -> out.add(u.getAdmissionId()));
        return out;
    }

    // ------------------------------------------------------------------ 查看

    private static boolean has(String perm) { return CurrentUser.get().has(perm); }
    private static boolean isReviewer() { return has("emr:finalqc"); }
    private static boolean isArchivist() { return has("emr:archive"); }

    /** 质控员、病案室查阅全院；医生按住院数据范围校验。 */
    private AdmissionVO access(Long admissionId) {
        if (!isReviewer() && !isArchivist() && !has("emr:qc")) admissions.orderContext(admissionId);
        return admissions.view(admissionId);
    }

    private EmrCase caseOf(Long admissionId) {
        return cases.selectOne(new LambdaQueryWrapper<EmrCase>().eq(EmrCase::getAdmissionId, admissionId));
    }

    private EmrCase caseById(Long id) {
        EmrCase c = cases.selectById(id);
        if (c == null) throw BizException.notFound("emrCase");
        return c;
    }

    private List<CaseDefect> defectsOf(Long caseId) {
        return defects.selectList(new LambdaQueryWrapper<CaseDefect>().eq(CaseDefect::getCaseId, caseId)
                .orderByAsc(CaseDefect::getReviewRound).orderByAsc(CaseDefect::getCreatedAt));
    }

    /** 一次住院的病案（还没开始评审时 status 为 NONE，id 为空）。 */
    public CaseVO byAdmission(Long admissionId) {
        return vo(access(admissionId), caseOf(admissionId));
    }

    private CaseVO vo(AdmissionVO a, EmrCase c) {
        String st = c == null ? NONE : c.getStatus();
        var fp = frontPages.briefs(List.of(a.id())).get(a.id());
        String fpStatus = fp == null ? FrontPageService.NONE : fp.status();
        List<EmrDocument> ds = docs.selectList(new LambdaQueryWrapper<EmrDocument>()
                .select(EmrDocument::getId, EmrDocument::getDocType, EmrDocument::getTitle, EmrDocument::getStatus, EmrDocument::getAuthorName,
                        EmrDocument::getRecordAt, EmrDocument::getCreatedAt)
                .eq(EmrDocument::getAdmissionId, a.id()));
        List<DocBrief> docBriefs = ds.stream()
                .sorted(Comparator.comparing((EmrDocument d) -> EmrService.IPD_TYPES.indexOf(d.getDocType()))
                        .thenComparing(d -> d.getRecordAt() == null ? d.getCreatedAt() : d.getRecordAt()))
                .map(d -> new DocBrief(d.getId(), d.getDocType(), d.getTitle(), d.getStatus(), d.getAuthorName(), d.getRecordAt())).toList();
        int unfinished = (int) ds.stream().filter(d -> EmrService.DRAFT.equals(d.getStatus()) || EmrService.PENDING_SIGN.equals(d.getStatus())).count();
        boolean unlocking = !pendingUnlocks(List.of(a.id())).isEmpty();
        SessionUser u = CurrentUser.get();
        Map<Long, ScoreItem> itemMap = new HashMap<>();
        items.selectList(null).forEach(i -> itemMap.put(i.getId(), i));
        List<DefectRow> drs = c == null ? List.of() : defectsOf(c.getId()).stream().map(d -> {
            ScoreItem i = itemMap.get(d.getItemId());
            return new DefectRow(d.getId(), d.getReviewRound(), d.getItemId(), d.getItemCode(), d.getCategory(), d.getContent(),
                    i == null ? null : i.getContentEn(), d.getPoints(), d.getMaxPoints(), Integer.valueOf(1).equals(d.getVeto()), d.getQty(),
                    d.getPoints().multiply(BigDecimal.valueOf(d.getQty())), d.getSource(), d.getDocumentId(), d.getDocType(), d.getDocTitle(),
                    d.getNote(), d.getFixStatus(), d.getResponsibleName(), d.getFixedNote(), d.getFixedName(), d.getFixedAt(),
                    d.getVerifiedName(), d.getVerifiedAt(), d.getVerifyComment(), u.userId().equals(d.getResponsibleId()),
                    RETURNED.equals(st) && FIX_PENDING.equals(d.getFixStatus()) && u.has("emr:write"));
        }).toList();
        List<LogRow> lrs = c == null ? List.of() : logs.selectList(new LambdaQueryWrapper<CaseLog>().eq(CaseLog::getCaseId, c.getId())
                        .orderByAsc(CaseLog::getCreatedAt))
                .stream().map(l -> new LogRow(l.getAction(), l.getStatusAfter(), l.getReviewRound(), l.getOperatorName(), l.getComment(),
                        l.getCreatedAt())).toList();
        List<String> bl = blockers(st, fpStatus, unfinished, unlocking);
        LocalDate due = a.dischargedAt() == null ? null : a.dischargedAt().toLocalDate().plusDays(params.getInt("emr.archiveDays", 7));
        boolean overdue = !ARCHIVED.equals(st) && due != null && LocalDate.now().isAfter(due);
        Score sc = c == null ? null : scoreOf(c, true);
        boolean reviewer = isReviewer() && !ARCHIVED.equals(st) && DISCHARGED.contains(a.status());
        return new CaseVO(c == null ? null : c.getId(), a.id(), a.admissionNo(), a.patientId(), a.patientName(), a.patientNo(), a.genderCode(),
                a.age(), a.deptName(), a.deptNameEn(), a.doctorName(), a.doctorNameEn(), a.wardInAt(), a.dischargedAt(), a.days(), a.status(),
                st, c == null ? 0 : c.getReviewRound(), c == null ? null : c.getScore(), c == null ? null : c.getGrade(),
                sc != null && sc.veto(), c == null ? null : c.getFirstScore(), c == null ? null : c.getFirstGrade(),
                c == null ? 0 : c.getReturnCount(), c == null ? null : c.getRemark(), c == null ? null : c.getReviewerName(),
                c == null ? null : c.getReviewedAt(), c == null ? null : c.getPassedAt(), c == null ? null : c.getArchivedAt(),
                c == null ? null : c.getArchivedName(), fpStatus, fp == null ? null : fp.mainDiagCode(), fp == null ? null : fp.mainDiagName(),
                due, overdue, docBriefs, drs, lrs, bl, reviewer, isArchivist() && PASSED.equals(st) && bl.isEmpty(),
                isArchivist() && ARCHIVED.equals(st), params.getInt("emr.qcGradeA", 90), params.getInt("emr.qcGradeB", 75));
    }

    // ------------------------------------------------------------------ 评审（emr:finalqc）

    private AdmissionVO reviewable(Long admissionId) {
        AdmissionVO a = admissions.view(admissionId);
        if (!DISCHARGED.contains(a.status())) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.notDischarged");
        return a;
    }

    /** 开始评审：建立病案并自动检查。已开始的直接返回。 */
    @Transactional
    public CaseVO start(Long admissionId) {
        AdmissionVO a = reviewable(admissionId);
        EmrCase c = caseOf(admissionId);
        if (c == null) {
            c = new EmrCase();
            c.setAdmissionId(admissionId);
            c.setPatientId(a.patientId());
            c.setDeptId(a.deptId());
            c.setDischargedAt(a.dischargedAt());
            c.setStatus(SCORING);
            c.setReviewRound(1);
            c.setReturnCount(0);
            c.setVersion(0);
            cases.insert(c);
            autoDefects(c, a);
            rescore(c);
            cases.updateById(c);
            log(c, "START", null);
        }
        return vo(a, caseById(c.getId()));
    }

    /** 评审中（含整改后复审）才能改扣分。 */
    private EmrCase editable(Long caseId) {
        EmrCase c = caseById(caseId);
        if (ARCHIVED.equals(c.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.archived");
        if (!SCORING.equals(c.getStatus()) && !RECTIFIED.equals(c.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.notEditable");
        return c;
    }

    /** 重新自动检查：本轮自动发现、尚未整改的问题重新生成；已有的同一问题不重复。 */
    @Transactional
    public CaseVO recheck(Long caseId) {
        EmrCase c = editable(caseId);
        AdmissionVO a = reviewable(c.getAdmissionId());
        for (CaseDefect d : defectsOf(c.getId()))
            if (AUTO.equals(d.getSource()) && d.getReviewRound().equals(c.getReviewRound())
                    && (FIX_NONE.equals(d.getFixStatus()) || FIX_PENDING.equals(d.getFixStatus()))) defects.deleteById(d.getId());
        autoDefects(c, a);
        rescore(c);
        if (cases.updateById(c) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        return vo(a, caseById(caseId));
    }

    /** 自动检查生成扣分项。 */
    private void autoDefects(EmrCase c, AdmissionVO a) {
        Map<String, ScoreItem> byKey = new HashMap<>();
        for (ScoreItem i : items.selectList(new LambdaQueryWrapper<ScoreItem>().eq(ScoreItem::getEnabled, 1).isNotNull(ScoreItem::getAutoKey)))
            for (String k : i.getAutoKey().split(",")) byKey.putIfAbsent(k.trim(), i);
        Set<String> existing = new HashSet<>();
        defectsOf(c.getId()).forEach(d -> { if (d.getSourceKey() != null) existing.add(d.getSourceKey()); });
        List<EmrDocument> ds = docs.selectList(new LambdaQueryWrapper<EmrDocument>()
                .select(EmrDocument::getId, EmrDocument::getDocType, EmrDocument::getTitle, EmrDocument::getStatus,
                        EmrDocument::getAuthorId, EmrDocument::getAuthorName)
                .eq(EmrDocument::getAdmissionId, a.id()));
        Map<Long, EmrDocument> docMap = new HashMap<>();
        ds.forEach(d -> docMap.put(d.getId(), d));
        Set<String> types = new HashSet<>();
        ds.forEach(d -> types.add(d.getDocType()));
        Person doctor = attending(a);
        List<CaseDefect> out = new ArrayList<>();
        // 缺少的文书（单项否决）
        Set<String> missing = new HashSet<>();
        for (String t : List.of("ADMISSION_RECORD", "FIRST_COURSE")) if (!types.contains(t)) missing.add(t);
        boolean noDischarge = !types.contains("DISCHARGE_RECORD") && !types.contains("DEATH_RECORD");
        for (String t : missing) addAuto(out, byKey.get("MISSING:" + t), "MISSING:" + t, null, t, null, FIX_PENDING, doctor, existing, 1);
        if (noDischarge) addAuto(out, byKey.get("MISSING:DISCHARGE"), "MISSING:DISCHARGE", null, "DISCHARGE_RECORD", null, FIX_PENDING, doctor, existing, 1);
        // 书写时限、内容缺项
        for (EmrQcService.Item it : qc.forAdmission(a.id()).items()) {
            String fix;
            if (EmrQcService.LATE.equals(it.state())) fix = FIX_NONE;
            else if (EmrQcService.OVERDUE.equals(it.state())) {
                if (missing.contains(it.docType()) || (noDischarge && ("DISCHARGE_RECORD".equals(it.docType()) || "DEATH_RECORD".equals(it.docType()))))
                    continue;   // 已按缺文书扣分
                fix = FIX_PENDING;
            } else if (EmrQcService.DEFECT.equals(it.state())) fix = FIX_PENDING;
            else continue;
            EmrDocument d = it.docId() == null ? null : docMap.get(it.docId());
            String key = it.ruleCode() + ":" + (it.docId() != null ? it.docId() : it.anchorAt());
            String note = it.name() + (it.conceptId() != null || it.docTitle() == null ? "" : "（" + it.docTitle() + "）");
            addAuto(out, byKey.get(it.ruleCode()), key, d, it.docType(), note, fix, d == null ? doctor : author(d), existing, 1);
        }
        // 未审签、未提交的文书
        for (EmrDocument d : ds) {
            if (EmrService.PENDING_SIGN.equals(d.getStatus()))
                addAuto(out, byKey.get("UNSIGNED"), "UNSIGNED:" + d.getId(), d, d.getDocType(), d.getTitle(), FIX_PENDING, author(d), existing, 1);
            else if (EmrService.DRAFT.equals(d.getStatus()))
                addAuto(out, byKey.get("DRAFT"), "DRAFT:" + d.getId(), d, d.getDocType(), d.getTitle(), FIX_PENDING, author(d), existing, 1);
        }
        // 病案首页
        var fp = frontPages.briefs(List.of(a.id())).get(a.id());
        Person fpPerson = fp != null && fp.submittedBy() != null ? new Person(fp.submittedBy(), fp.submittedName()) : doctor;
        String fs = fp == null ? FrontPageService.NONE : fp.status();
        if (FrontPageService.NONE.equals(fs) || FrontPageService.DRAFT.equals(fs) || FrontPageService.RETURNED.equals(fs))
            addAuto(out, byKey.get("FP_NOT_SUBMITTED"), "FP_NOT_SUBMITTED", null, null, null, FIX_PENDING, fpPerson, existing, 1);
        else {
            int errors = frontPages.submitErrors(a.id());
            if (errors > 0) addAuto(out, byKey.get("FP_ERROR"), "FP_ERROR", null, null, null, FIX_PENDING, fpPerson, existing, errors);
        }
        for (CaseDefect d : out) {
            d.setCaseId(c.getId());
            d.setAdmissionId(a.id());
            d.setReviewRound(c.getReviewRound());
            d.setSource(AUTO);
            defects.insert(d);
        }
    }

    record Person(Long userId, String name) {}

    private static Person author(EmrDocument d) { return new Person(d.getAuthorId(), d.getAuthorName()); }

    /** 主管医师（住院记录上的医师对应的账号）。 */
    private Person attending(AdmissionVO a) {
        return new Person(users.idByStaffId(a.doctorId()), a.doctorName());
    }

    private static void addAuto(List<CaseDefect> out, ScoreItem item, String key, EmrDocument doc, String docType, String note, String fix,
                                Person resp, Set<String> existing, int qty) {
        if (item == null || existing.contains(key)) return;
        existing.add(key);
        CaseDefect d = fromItem(item);
        d.setSourceKey(key.length() > 80 ? key.substring(0, 80) : key);
        d.setQty(Math.min(99, Math.max(1, qty)));
        if (doc != null) { d.setDocumentId(doc.getId()); d.setDocType(doc.getDocType()); d.setDocTitle(doc.getTitle()); }
        else d.setDocType(docType != null ? docType : item.getDocType());
        d.setNote(note == null ? null : note.length() > 500 ? note.substring(0, 500) : note);
        d.setFixStatus(fix);
        if (resp != null) { d.setResponsibleId(resp.userId()); d.setResponsibleName(resp.name()); }
        out.add(d);
    }

    private static CaseDefect fromItem(ScoreItem i) {
        CaseDefect d = new CaseDefect();
        d.setItemId(i.getId());
        d.setItemCode(i.getCode());
        d.setCategory(i.getCategory());
        d.setContent(i.getContent());
        d.setPoints(i.getPoints());
        d.setMaxPoints(i.getMaxPoints());
        d.setVeto(i.getVeto());
        return d;
    }

    /** 人工添加扣分项。 */
    @Transactional
    public CaseVO addDefect(Long caseId, DefectForm f) {
        EmrCase c = editable(caseId);
        AdmissionVO a = admissions.view(c.getAdmissionId());
        if (f == null || f.itemId() == null) throw new BizException("error.validation", "itemId");
        ScoreItem i = items.selectById(f.itemId());
        if (i == null || !Integer.valueOf(1).equals(i.getEnabled())) throw new BizException("error.validation", "itemId");
        CaseDefect d = fromItem(i);
        d.setCaseId(c.getId());
        d.setAdmissionId(c.getAdmissionId());
        d.setReviewRound(c.getReviewRound());
        d.setSource(MANUAL);
        d.setDocType(i.getDocType());
        applyForm(d, f, a);
        defects.insert(d);
        rescore(c);
        if (cases.updateById(c) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        return vo(a, caseById(caseId));
    }

    /** 修改扣分项（处数、文书、说明、是否需整改）；已整改的不能改。 */
    @Transactional
    public CaseVO updateDefect(Long defectId, DefectForm f) {
        CaseDefect d = defect(defectId);
        EmrCase c = editable(d.getCaseId());
        if (!FIX_NONE.equals(d.getFixStatus()) && !FIX_PENDING.equals(d.getFixStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.defectLocked");
        if (f == null) throw new BizException("error.validation", "body");
        AdmissionVO a = admissions.view(c.getAdmissionId());
        applyForm(d, f, a);
        if (defects.updateById(d) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        rescore(c);
        if (cases.updateById(c) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        return vo(a, caseById(c.getId()));
    }

    @Transactional
    public CaseVO deleteDefect(Long defectId) {
        CaseDefect d = defect(defectId);
        EmrCase c = editable(d.getCaseId());
        if (!FIX_NONE.equals(d.getFixStatus()) && !FIX_PENDING.equals(d.getFixStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.defectLocked");
        defects.deleteById(d.getId());
        rescore(c);
        if (cases.updateById(c) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        return vo(admissions.view(c.getAdmissionId()), caseById(c.getId()));
    }

    private void applyForm(CaseDefect d, DefectForm f, AdmissionVO a) {
        int qty = f.qty() == null ? (d.getQty() == null ? 1 : d.getQty()) : f.qty();
        if (qty < 1 || qty > 99) throw new BizException("error.validation", "qty");
        d.setQty(qty);
        String note = f.note() == null ? d.getNote() : f.note().trim();
        if (note != null && note.length() > 500) throw new BizException("error.validation", "note");
        d.setNote(note == null || note.isEmpty() ? null : note);
        EmrDocument doc = null;
        if (f.documentId() != null) {
            doc = docs.selectById(f.documentId());
            if (doc == null || !a.id().equals(doc.getAdmissionId())) throw new BizException("error.validation", "documentId");
            d.setDocumentId(doc.getId());
            d.setDocType(doc.getDocType());
            d.setDocTitle(doc.getTitle());
        } else if (d.getSource() == null || MANUAL.equals(d.getSource())) {
            d.setDocumentId(null);
            d.setDocTitle(null);
        }
        if (f.fixRequired() != null || d.getFixStatus() == null)
            d.setFixStatus(f.fixRequired() == null || f.fixRequired() ? FIX_PENDING : FIX_NONE);
        // 责任医师：关联文书的书写人；首页问题为首页提交人；否则主管医师
        Person p;
        if (doc != null) p = author(doc);
        else if (d.getDocumentId() != null && d.getResponsibleId() != null) p = new Person(d.getResponsibleId(), d.getResponsibleName());
        else if ("FRONT_PAGE".equals(d.getCategory())) {
            var fp = frontPages.briefs(List.of(a.id())).get(a.id());
            p = fp != null && fp.submittedBy() != null ? new Person(fp.submittedBy(), fp.submittedName()) : attending(a);
        } else p = attending(a);
        d.setResponsibleId(p.userId());
        d.setResponsibleName(p.name());
    }

    private CaseDefect defect(Long id) {
        CaseDefect d = defects.selectById(id);
        if (d == null) throw BizException.notFound("emrCaseDefect");
        return d;
    }

    private static String comment(CommentForm f, boolean required, String requiredKey) {
        String c = f == null || f.comment() == null ? "" : f.comment().trim();
        if (c.isEmpty()) {
            if (required) throw new BizException(requiredKey);
            return null;
        }
        if (c.length() > 500) throw new BizException("error.validation", "comment");
        return c;
    }

    /** 退回整改：需整改的问题通知责任医师；关联的已完成文书质控退回为草稿，首页问题把首页退回医生。 */
    @Transactional
    public CaseVO returnForFix(Long caseId, CommentForm f) {
        EmrCase c = editable(caseId);
        AdmissionVO a = reviewable(c.getAdmissionId());
        List<CaseDefect> pending = defectsOf(caseId).stream().filter(d -> FIX_PENDING.equals(d.getFixStatus())).toList();
        if (pending.isEmpty()) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.nothingToFix");
        String remark = comment(f, false, null);
        Map<Long, List<String>> byDoc = new LinkedHashMap<>();
        List<String> fpIssues = new ArrayList<>();
        for (CaseDefect d : pending) {
            String text = d.getContent() + (d.getNote() == null ? "" : "：" + d.getNote());
            if (d.getDocumentId() != null) byDoc.computeIfAbsent(d.getDocumentId(), k -> new ArrayList<>()).add(text);
            else if ("FRONT_PAGE".equals(d.getCategory())) fpIssues.add(text);
        }
        for (var e : byDoc.entrySet()) {
            EmrDocument doc = docs.selectById(e.getKey());
            if (doc != null && (EmrService.SUBMITTED.equals(doc.getStatus()) || EmrService.PENDING_SIGN.equals(doc.getStatus())))
                emr.qcReturn(doc.getId(), new EmrService.ReturnForm(clip("终末质控：" + String.join("；", e.getValue()))));
        }
        if (!fpIssues.isEmpty()) frontPages.returnForQc(a.id(), clip("终末质控：" + String.join("；", fpIssues)));
        freezeFirst(c);
        c.setStatus(RETURNED);
        c.setReturnCount(c.getReturnCount() + 1);
        decide(c, remark);
        rescore(c);
        if (cases.updateById(c) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        log(c, "RETURN", remark);
        return vo(a, caseById(caseId));
    }

    private static String clip(String s) { return s.length() > 500 ? s.substring(0, 499) + "…" : s; }

    private static void decide(EmrCase c, String remark) {
        SessionUser u = CurrentUser.get();
        if (remark != null) c.setRemark(remark);
        c.setReviewerId(u.userId());
        c.setReviewerName(u.displayName());
        c.setReviewedAt(LocalDateTime.now());
    }

    /** 评审通过：没有待整改、待复核的问题，文书全部完成。 */
    @Transactional
    public CaseVO pass(Long caseId, CommentForm f) {
        EmrCase c = caseById(caseId);
        if (ARCHIVED.equals(c.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.archived");
        if (!SCORING.equals(c.getStatus()) && !RECTIFIED.equals(c.getStatus()) && !RETURNED.equals(c.getStatus()))
            throw new BizException(HttpStatus.CONFLICT, "emr.fqc.notEditable");
        AdmissionVO a = reviewable(c.getAdmissionId());
        if (defectsOf(caseId).stream().anyMatch(d -> FIX_PENDING.equals(d.getFixStatus()) || FIX_FIXED.equals(d.getFixStatus())))
            throw new BizException(HttpStatus.CONFLICT, "emr.fqc.unresolved");
        if (unfinishedDocs(List.of(a.id())).getOrDefault(a.id(), 0) > 0) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.docsUnfinished");
        String remark = comment(f, false, null);
        freezeFirst(c);
        c.setStatus(PASSED);
        c.setPassedAt(LocalDateTime.now());
        decide(c, remark);
        rescore(c);
        if (cases.updateById(c) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        log(c, "PASS", remark);
        return vo(a, caseById(caseId));
    }

    /** 重新评审：已通过（未归档）的病案回到评审中，进入下一轮。 */
    @Transactional
    public CaseVO reopen(Long caseId, CommentForm f) {
        EmrCase c = caseById(caseId);
        if (ARCHIVED.equals(c.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.archived");
        if (!PASSED.equals(c.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.notPassed");
        String reason = comment(f, true, "emr.fqc.reasonRequired");
        c.setStatus(SCORING);
        c.setReviewRound(c.getReviewRound() + 1);
        c.setPassedAt(null);
        if (cases.updateById(c) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        log(c, "REOPEN", reason);
        return vo(admissions.view(c.getAdmissionId()), caseById(caseId));
    }

    /** 复核：已整改（或质控员确认已改好的待整改）问题复核通过；退回中全部处理完则进入"整改完成待复审"。 */
    @Transactional
    public CaseVO verify(Long defectId) {
        CaseDefect d = defect(defectId);
        EmrCase c = caseById(d.getCaseId());
        if (!RETURNED.equals(c.getStatus()) && !RECTIFIED.equals(c.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.notEditable");
        if (!FIX_FIXED.equals(d.getFixStatus()) && !FIX_PENDING.equals(d.getFixStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.defectLocked");
        SessionUser u = CurrentUser.get();
        d.setFixStatus(FIX_VERIFIED);
        d.setVerifiedName(u.displayName());
        d.setVerifiedAt(LocalDateTime.now());
        d.setVerifyComment(null);
        if (defects.updateById(d) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        log(c, "VERIFY", d.getContent());
        afterFix(c);
        rescore(c);
        if (cases.updateById(c) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        return vo(admissions.view(c.getAdmissionId()), caseById(c.getId()));
    }

    /** 复核不通过：回到待整改（写明意见），质控员再次退回整改时通知医师。 */
    @Transactional
    public CaseVO reject(Long defectId, CommentForm f) {
        CaseDefect d = defect(defectId);
        EmrCase c = caseById(d.getCaseId());
        if (!RECTIFIED.equals(c.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.notEditable");
        if (!FIX_FIXED.equals(d.getFixStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.defectLocked");
        String cm = comment(f, true, "emr.fqc.commentRequired");
        d.setFixStatus(FIX_PENDING);
        d.setVerifyComment(cm);
        d.setVerifiedName(CurrentUser.get().displayName());
        d.setVerifiedAt(LocalDateTime.now());
        if (defects.updateById(d) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        log(c, "REJECT", clip(d.getContent() + "：" + cm));
        return vo(admissions.view(c.getAdmissionId()), caseById(c.getId()));
    }

    /** 退回中没有待整改的问题了：进入"整改完成待复审"，下一轮评审。 */
    private void afterFix(EmrCase c) {
        if (!RETURNED.equals(c.getStatus())) return;
        if (defectsOf(c.getId()).stream().anyMatch(x -> FIX_PENDING.equals(x.getFixStatus()))) return;
        c.setStatus(RECTIFIED);
        c.setReviewRound(c.getReviewRound() + 1);
        log(c, "RECTIFIED", null);
    }

    // ------------------------------------------------------------------ 医师整改（emr:write）

    /** 标记已整改：关联的文书须已重新完成（提交、审签），首页问题须首页已重新提交，缺少的文书须已补写完成。 */
    @Transactional
    public CaseVO fix(Long defectId, CommentForm f) {
        CaseDefect d = defect(defectId);
        EmrCase c = caseById(d.getCaseId());
        if (!has("emr:write")) throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden");
        admissions.orderContext(c.getAdmissionId());
        if (ARCHIVED.equals(c.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.archived");
        if (!RETURNED.equals(c.getStatus()) || !FIX_PENDING.equals(d.getFixStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.notFixable");
        if (d.getDocumentId() != null) {
            EmrDocument doc = docs.selectById(d.getDocumentId());
            if (doc != null && !EmrService.SUBMITTED.equals(doc.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.fqc.docUnfinished", doc.getTitle());
        } else if (d.getSourceKey() != null && d.getSourceKey().startsWith("MISSING:")) {
            List<String> need = "MISSING:DISCHARGE".equals(d.getSourceKey()) ? List.of("DISCHARGE_RECORD", "DEATH_RECORD")
                    : List.of(d.getSourceKey().substring("MISSING:".length()));
            if (docs.selectCount(new LambdaQueryWrapper<EmrDocument>().eq(EmrDocument::getAdmissionId, c.getAdmissionId())
                    .in(EmrDocument::getDocType, need).eq(EmrDocument::getStatus, EmrService.SUBMITTED)) == 0)
                throw new BizException(HttpStatus.CONFLICT, "emr.fqc.docMissing");
        } else if ("FRONT_PAGE".equals(d.getCategory())) {
            var fp = frontPages.briefs(List.of(c.getAdmissionId())).get(c.getAdmissionId());
            if (fp == null || (!FrontPageService.SUBMITTED.equals(fp.status()) && !FrontPageService.CODED.equals(fp.status())))
                throw new BizException(HttpStatus.CONFLICT, "emr.fqc.fpUnfinished");
        }
        String note = comment(f, false, null);
        SessionUser u = CurrentUser.get();
        d.setFixStatus(FIX_FIXED);
        d.setFixedNote(note);
        d.setFixedName(u.displayName());
        d.setFixedAt(LocalDateTime.now());
        if (defects.updateById(d) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        log(c, "FIX", clip(d.getContent() + (note == null ? "" : "：" + note)));
        afterFix(c);
        if (cases.updateById(c) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        return vo(admissions.view(c.getAdmissionId()), caseById(c.getId()));
    }

    /** 我负责的待整改问题（页头提醒）。 */
    public List<MineRow> mine() {
        Long me = CurrentUser.get().userId();
        List<CaseDefect> ds = defects.selectList(new LambdaQueryWrapper<CaseDefect>().eq(CaseDefect::getResponsibleId, me)
                .eq(CaseDefect::getFixStatus, FIX_PENDING).last("LIMIT 200"));
        if (ds.isEmpty()) return List.of();
        Map<Long, EmrCase> cm = new HashMap<>();
        cases.selectList(new LambdaQueryWrapper<EmrCase>().in(EmrCase::getId, ds.stream().map(CaseDefect::getCaseId).distinct().toList())
                .eq(EmrCase::getStatus, RETURNED)).forEach(c -> cm.put(c.getId(), c));
        if (cm.isEmpty()) return List.of();
        Map<Long, AdmissionVO> am = new HashMap<>();
        admissions.views(cm.values().stream().map(EmrCase::getAdmissionId).toList()).forEach(a -> am.put(a.id(), a));
        Map<Long, ScoreItem> itemMap = new HashMap<>();
        items.selectList(null).forEach(i -> itemMap.put(i.getId(), i));
        List<MineRow> out = new ArrayList<>();
        for (CaseDefect d : ds) {
            EmrCase c = cm.get(d.getCaseId());
            if (c == null) continue;
            AdmissionVO a = am.get(c.getAdmissionId());
            ScoreItem i = itemMap.get(d.getItemId());
            out.add(new MineRow(d.getId(), c.getId(), c.getAdmissionId(), a == null ? null : a.admissionNo(), c.getPatientId(),
                    a == null ? null : a.patientName(), c.getDischargedAt(), d.getItemCode(), d.getCategory(), d.getContent(),
                    i == null ? null : i.getContentEn(), d.getNote(), d.getDocumentId(), d.getDocType(), d.getDocTitle(), d.getVerifyComment(),
                    c.getReviewedAt()));
        }
        out.sort(Comparator.comparing(MineRow::returnedAt, Comparator.nullsLast(Comparator.naturalOrder())));
        return out;
    }

    // ------------------------------------------------------------------ 归档（emr:archive）

    @Transactional
    public CaseVO archive(Long admissionId) {
        AdmissionVO a = admissions.view(admissionId);
        EmrCase c = caseOf(admissionId);
        if (c == null || !PASSED.equals(c.getStatus()) && !ARCHIVED.equals(c.getStatus()))
            throw new BizException(HttpStatus.CONFLICT, "emr.arc.notReady");
        if (ARCHIVED.equals(c.getStatus())) return vo(a, c);
        var fp = frontPages.briefs(List.of(admissionId)).get(admissionId);
        List<String> bl = blockers(c.getStatus(), fp == null ? FrontPageService.NONE : fp.status(),
                unfinishedDocs(List.of(admissionId)).getOrDefault(admissionId, 0), !pendingUnlocks(List.of(admissionId)).isEmpty());
        if (!bl.isEmpty()) throw new BizException(HttpStatus.CONFLICT, "emr.arc.notReady");
        SessionUser u = CurrentUser.get();
        c.setStatus(ARCHIVED);
        c.setArchivedAt(LocalDateTime.now());
        c.setArchivedBy(u.userId());
        c.setArchivedName(u.displayName());
        if (cases.updateById(c) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        log(c, "ARCHIVE", null);
        return vo(a, caseById(c.getId()));
    }

    /** 撤销归档（写明原因）：回到"质控通过"，可再修改（解锁、退回）后重新归档。 */
    @Transactional
    public CaseVO unarchive(Long admissionId, CommentForm f) {
        EmrCase c = caseOf(admissionId);
        if (c == null || !ARCHIVED.equals(c.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.arc.notArchived");
        String reason = comment(f, true, "emr.fqc.reasonRequired");
        c.setStatus(PASSED);
        c.setArchivedAt(null);
        c.setArchivedBy(null);
        c.setArchivedName(null);
        if (cases.updateById(c) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        log(c, "UNARCHIVE", reason);
        return vo(admissions.view(admissionId), caseById(c.getId()));
    }

    /** 调阅已归档病案：登记目的后才能查看。 */
    @Transactional
    public void recordAccess(Long admissionId, AccessForm f) {
        EmrCase c = caseOf(admissionId);
        if (c == null || !ARCHIVED.equals(c.getStatus())) throw new BizException(HttpStatus.CONFLICT, "emr.arc.notArchived");
        String purpose = f == null || f.purpose() == null ? "" : f.purpose().trim();
        if (purpose.isEmpty()) throw new BizException("emr.arc.purposeRequired");
        if (purpose.length() > 8) throw new BizException("error.validation", "purpose");
        String remark = f.remark() == null ? null : f.remark().trim();
        if (remark != null && remark.length() > 200) throw new BizException("error.validation", "remark");
        SessionUser u = CurrentUser.get();
        ArchiveAccess r = new ArchiveAccess();
        r.setCaseId(c.getId());
        r.setAdmissionId(admissionId);
        r.setPatientId(c.getPatientId());
        r.setUserId(u.userId());
        r.setUserName(u.displayName());
        r.setPurpose(purpose);
        r.setRemark(remark == null || remark.isEmpty() ? null : remark);
        access.insert(r);
    }

    /** 调阅记录（默认近 30 天，最多 500 条）；admissionId 不为空时只看这份病案。 */
    public List<AccessRow> accessLog(LocalDate from, LocalDate to, Long admissionId) {
        LocalDate t = to == null ? LocalDate.now() : to;
        LocalDate f = from == null ? t.minusDays(30) : from;
        List<ArchiveAccess> list = access.selectList(new LambdaQueryWrapper<ArchiveAccess>()
                .eq(admissionId != null, ArchiveAccess::getAdmissionId, admissionId)
                .ge(admissionId == null, ArchiveAccess::getCreatedAt, f.atStartOfDay())
                .lt(admissionId == null, ArchiveAccess::getCreatedAt, t.plusDays(1).atStartOfDay())
                .orderByDesc(ArchiveAccess::getCreatedAt).last("LIMIT 500"));
        Map<Long, AdmissionVO> am = new HashMap<>();
        admissions.views(list.stream().map(ArchiveAccess::getAdmissionId).distinct().toList()).forEach(a -> am.put(a.id(), a));
        return list.stream().map(r -> {
            AdmissionVO a = am.get(r.getAdmissionId());
            return new AccessRow(r.getId(), r.getAdmissionId(), a == null ? null : a.admissionNo(), r.getPatientId(),
                    a == null ? null : a.patientName(), r.getUserName(), r.getPurpose(), r.getRemark(), r.getCreatedAt());
        }).toList();
    }

    // ------------------------------------------------------------------ 统计

    /** 按科室统计（出院日期范围，默认本月）：出院人数、已评审、初评甲乙丙、通过后的终评甲乙丙、退回、归档、按时归档。 */
    public Stats stats(LocalDate from, LocalDate to) {
        LocalDate t = to == null ? LocalDate.now() : to;
        LocalDate f = from == null ? t.withDayOfMonth(1) : from;
        Map<Long, Integer> discharged = admissions.dischargedCountByDept(f, t);
        List<EmrCase> list = cases.selectList(new LambdaQueryWrapper<EmrCase>()
                .ge(EmrCase::getDischargedAt, f.atStartOfDay()).lt(EmrCase::getDischargedAt, t.plusDays(1).atStartOfDay()));
        int days = params.getInt("emr.archiveDays", 7);
        Set<Long> deptIds = new TreeSet<>(discharged.keySet());
        list.forEach(c -> { if (c.getDeptId() != null) deptIds.add(c.getDeptId()); });
        List<StatRow> rows = new ArrayList<>();
        for (Long d : deptIds) {
            List<EmrCase> cs = list.stream().filter(c -> d.equals(c.getDeptId())).toList();
            Dept dept = null;
            try { dept = depts.get(d); } catch (BizException e) { /* 科室已删除 */ }
            rows.add(stat(d, dept == null ? String.valueOf(d) : dept.getName(), dept == null ? null : dept.getNameEn(),
                    discharged.getOrDefault(d, 0), cs, days));
        }
        StatRow total = stat(null, null, null, discharged.values().stream().mapToInt(Integer::intValue).sum(), list, days);
        return new Stats(f, t, rows, total);
    }

    static StatRow stat(Long deptId, String name, String nameEn, int discharged, List<EmrCase> cs, int archiveDays) {
        List<EmrCase> reviewed = cs.stream().filter(c -> c.getFirstScore() != null).toList();
        List<EmrCase> passed = cs.stream().filter(c -> PASSED.equals(c.getStatus()) || ARCHIVED.equals(c.getStatus())).toList();
        List<EmrCase> archived = cs.stream().filter(c -> ARCHIVED.equals(c.getStatus())).toList();
        int onTime = (int) archived.stream().filter(c -> c.getDischargedAt() == null || c.getArchivedAt() == null
                || !c.getArchivedAt().toLocalDate().isAfter(c.getDischargedAt().toLocalDate().plusDays(archiveDays))).count();
        return new StatRow(deptId, name, nameEn, discharged, reviewed.size(), avg(reviewed.stream().map(EmrCase::getFirstScore).toList()),
                count(reviewed, true, "A"), count(reviewed, true, "B"), count(reviewed, true, "C"), passed.size(),
                avg(passed.stream().map(EmrCase::getScore).toList()), count(passed, false, "A"), count(passed, false, "B"),
                count(passed, false, "C"), (int) cs.stream().filter(c -> c.getReturnCount() != null && c.getReturnCount() > 0).count(),
                archived.size(), onTime);
    }

    private static int count(List<EmrCase> cs, boolean first, String g) {
        return (int) cs.stream().filter(c -> g.equals(first ? c.getFirstGrade() : c.getGrade())).count();
    }

    private static BigDecimal avg(List<BigDecimal> vs) {
        List<BigDecimal> l = vs.stream().filter(Objects::nonNull).toList();
        if (l.isEmpty()) return null;
        return l.stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(l.size()), 1, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------ 记录

    private void log(EmrCase c, String action, String comment) {
        CaseLog l = new CaseLog();
        l.setCaseId(c.getId());
        l.setAction(action);
        l.setStatusAfter(c.getStatus());
        l.setReviewRound(c.getReviewRound());
        l.setOperatorName(CurrentUser.get().displayName());
        l.setComment(comment);
        logs.insert(l);
    }
}
