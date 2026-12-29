package com.his.emr;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.emr.EmrEntities.*;
import com.his.ipd.AdmissionService;
import com.his.ipd.AdmissionService.AdmissionVO;
import com.his.ipd.CareLevelProvider;
import com.his.security.CurrentUser;
import com.his.system.service.ParamService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 书写时限提醒（EMR-06）与环节质控（EMR-08）：按质控规则实时检查运行病历，不落库。
 * <ul>
 *   <li>时限规则：入科（入院记录 24h、首次病程 8h、上级医师首次查房 48h）、转出（转出记录转出前）、转入（转入记录 24h）、
 *       出院 / 死亡（出院记录、死亡记录 24h）、病程间隔（病危 1 天、病重 2 天、病情稳定 3 天）</li>
 *   <li>文书以首次提交时间为完成时间；病程间隔按记录时间；病情来自护士校对过的病情医嘱</li>
 *   <li>内容规则：已提交过的文书中数据元不能为空、长度不超过上限（服务端检查，不依赖模板上的必填设置）</li>
 *   <li>结果：DONE 按时完成 / LATE 超时完成 / DUE 待完成 / SOON 即将到期（不足 emr.timeWarnHours）/ OVERDUE 超时未完成 / DEFECT 内容缺陷</li>
 * </ul>
 */
@Service
public class EmrQcService {
    public static final String DONE = "DONE", LATE = "LATE", DUE = "DUE", SOON = "SOON", OVERDUE = "OVERDUE", DEFECT = "DEFECT";
    /** 问题项（列表、提醒只显示这些） */
    static final Set<String> ISSUES = Set.of(LATE, SOON, OVERDUE, DEFECT);
    /** 计入病程间隔的文书：首次病程、日常病程、查房、转科记录 */
    static final Set<String> PROGRESS_TYPES = Set.of("FIRST_COURSE", "DAILY_COURSE", "WARD_ROUND", "TRANSFER_NOTE");
    static final String CRITICAL = "CRITICAL", SERIOUS = "SERIOUS", STABLE = "STABLE";
    /** 出院已结算的患者，结算后多少天内仍算运行病历（出院记录时限） */
    static final int SETTLED_DAYS = 7;

    private final QcRuleMapper rules;
    private final DocumentMapper docs;
    private final AdmissionService admissions;
    private final ObjectProvider<CareLevelProvider> careLevels;
    private final ParamService params;
    private final JsonMapper json;

    public EmrQcService(QcRuleMapper rules, DocumentMapper docs, AdmissionService admissions, ObjectProvider<CareLevelProvider> careLevels,
                        ParamService params, JsonMapper json) {
        this.rules = rules; this.docs = docs; this.admissions = admissions; this.careLevels = careLevels; this.params = params; this.json = json;
    }

    // ------------------------------------------------------------------ DTO

    /** 一条检查结果。时限项：anchorAt 锚点时间、deadline 截止（转出前完成且尚未转出时为空）、doneAt 完成时间；内容项：conceptId、length。 */
    public record Item(String ruleCode, String kind, String docType, String name, String nameEn, String anchor, String illState,
                       Integer hours, String state, LocalDateTime anchorAt, LocalDateTime deadline, LocalDateTime doneAt,
                       Long docId, String docTitle, String docStatus, String conceptId, Integer length, Integer maxLen) {}
    public record Summary(int overdue, int late, int soon, int defect) {
        public int issues() { return overdue + late + soon + defect; }
    }
    public record AdmissionCheck(Long admissionId, String illState, Summary summary, List<Item> items) {}
    /** 我主管患者的提醒 */
    public record Reminder(Long admissionId, Long patientId, String patientName, String admissionNo, String bedNo, String wardName,
                           String wardNameEn, Item item) {}
    /** 环节质控：一个住院 */
    public record RunningRow(Long admissionId, String admissionNo, Long patientId, String patientName, String genderCode, String age,
                             Long deptId, String deptName, String deptNameEn, String wardName, String wardNameEn, String bedNo,
                             String doctorName, String doctorNameEn, String status, LocalDateTime wardInAt, LocalDateTime dischargedAt,
                             int days, String illState, Summary summary, List<Item> items) {}
    public record RuleRow(Long id, String code, String kind, String docType, String anchor, String illState, Integer hours,
                          String conceptId, Integer maxLen, String name, String nameEn, String basis, boolean enabled) {}
    public record RuleForm(Integer hours, Integer maxLen, Boolean enabled) {}

    // 计算输入（与数据库解耦，便于单元测试）
    record Adm(Long id, String status, Long deptId, LocalDateTime wardInAt, LocalDateTime dischargedAt, String dischargeWay,
               Long transferDeptId, LocalDateTime transferOutAt) {}
    record Doc(Long id, String docType, String title, String status, Long deptId, LocalDateTime createdAt, LocalDateTime recordAt,
               LocalDateTime firstSubmittedAt, Map<String, StructuredExtractor.Value> structured) {}
    record Stay(Long deptId, LocalDateTime startAt, LocalDateTime endAt, String reason) {}
    record Cond(String state, LocalDateTime from, LocalDateTime to) {}
    record Rule(String code, String kind, String docType, String anchor, String illState, Integer hours, String conceptId, Integer maxLen,
                String name, String nameEn) {}

    // ------------------------------------------------------------------ 接口

    /** 一次住院的全部检查结果（按住院数据范围校验）。 */
    public AdmissionCheck forAdmission(Long admissionId) {
        admissions.orderContext(admissionId);
        AdmissionVO a = admissions.view(admissionId);
        List<Item> items = evaluateAll(List.of(a)).get(admissionId);
        return new AdmissionCheck(admissionId, a.illState(), summarize(items), items);
    }

    /** 多个住院的问题数（住院医生站患者列表用；不在数据范围内的跳过）。 */
    public Map<Long, Summary> summaries(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return Map.of();
        List<Long> ok = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(ids)) {
            if (ok.size() >= 200) break;
            try { admissions.orderContext(id); ok.add(id); } catch (BizException e) { /* 不在数据范围或不存在 */ }
        }
        Map<Long, List<Item>> all = evaluateAll(admissions.views(ok));
        Map<Long, Summary> out = new LinkedHashMap<>();
        all.forEach((k, v) -> out.put(k, summarize(v)));
        return out;
    }

    /** 我主管的患者中超时未完成、即将到期的项目（页头提醒）。 */
    public List<Reminder> mine() {
        if (CurrentUser.get().staffId() == null) return List.of();
        List<AdmissionVO> list = admissions.running(null, null, true, SETTLED_DAYS);
        Map<Long, List<Item>> all = evaluateAll(list);
        List<Reminder> out = new ArrayList<>();
        for (AdmissionVO a : list) {
            for (Item i : all.getOrDefault(a.id(), List.of())) {
                if (OVERDUE.equals(i.state()) || SOON.equals(i.state()))
                    out.add(new Reminder(a.id(), a.patientId(), a.patientName(), a.admissionNo(), a.bedNo(), a.wardName(), a.wardNameEn(), i));
            }
        }
        // 超时的在前，再按截止时间
        out.sort(Comparator.comparing((Reminder r) -> OVERDUE.equals(r.item().state()) ? 0 : 1)
                .thenComparing(r -> r.item().deadline() == null ? LocalDateTime.MAX : r.item().deadline()));
        return out;
    }

    /** 环节质控：全院运行病历（可按科室、住院号 / 姓名过滤），只返回问题项。 */
    public List<RunningRow> running(Long deptId, String keyword, boolean issuesOnly) {
        List<AdmissionVO> list = admissions.running(deptId, keyword, false, SETTLED_DAYS);
        Map<Long, List<Item>> all = evaluateAll(list);
        List<RunningRow> out = new ArrayList<>();
        for (AdmissionVO a : list) {
            List<Item> items = all.getOrDefault(a.id(), List.of());
            Summary sm = summarize(items);
            if (issuesOnly && sm.issues() == 0) continue;
            out.add(new RunningRow(a.id(), a.admissionNo(), a.patientId(), a.patientName(), a.genderCode(), a.age(), a.deptId(), a.deptName(),
                    a.deptNameEn(), a.wardName(), a.wardNameEn(), a.bedNo(), a.doctorName(), a.doctorNameEn(), a.status(), a.wardInAt(),
                    a.dischargedAt(), a.days(), a.illState(), sm, items.stream().filter(i -> ISSUES.contains(i.state())).toList()));
        }
        // 问题多的在前
        out.sort(Comparator.comparing((RunningRow r) -> -r.summary().overdue()).thenComparing(r -> -r.summary().issues()));
        return out;
    }

    public List<RuleRow> rules() {
        return rules.selectList(new LambdaQueryWrapper<EmrQcRule>().orderByAsc(EmrQcRule::getSortNo)).stream().map(EmrQcService::row).toList();
    }

    /** 调整规则：时限小时数（0–720）、长度上限（1–2000）、启停。规则本身由系统预置，不能新增删除。 */
    @Transactional
    public RuleRow updateRule(Long id, RuleForm f) {
        EmrQcRule r = rules.selectById(id);
        if (r == null) throw BizException.notFound("emrQcRule");
        if (f == null) throw new BizException("error.validation", "body");
        if (EmrQcRule.TIME.equals(r.getKind()) && f.hours() != null) {
            if (f.hours() < 0 || f.hours() > 720) throw new BizException("error.validation", "hours");
            r.setHours(f.hours());
        }
        if (EmrQcRule.FIELD.equals(r.getKind()) && r.getMaxLen() != null && f.maxLen() != null) {
            if (f.maxLen() < 1 || f.maxLen() > 2000) throw new BizException("error.validation", "maxLen");
            r.setMaxLen(f.maxLen());
        }
        if (f.enabled() != null) r.setEnabled(f.enabled() ? 1 : 0);
        if (rules.updateById(r) != 1) throw new BizException(HttpStatus.CONFLICT, "error.concurrentUpdate");
        return row(rules.selectById(id));
    }

    private static RuleRow row(EmrQcRule r) {
        return new RuleRow(r.getId(), r.getCode(), r.getKind(), r.getDocType(), r.getAnchor(), r.getIllState(), r.getHours(), r.getConceptId(),
                r.getMaxLen(), r.getName(), r.getNameEn(), r.getBasis(), Integer.valueOf(1).equals(r.getEnabled()));
    }

    // ------------------------------------------------------------------ 批量取数

    private Map<Long, List<Item>> evaluateAll(List<AdmissionVO> list) {
        Map<Long, List<Item>> out = new LinkedHashMap<>();
        if (list.isEmpty()) return out;
        List<Long> ids = list.stream().map(AdmissionVO::id).toList();
        List<Rule> rs = rules.selectList(new LambdaQueryWrapper<EmrQcRule>().eq(EmrQcRule::getEnabled, 1).orderByAsc(EmrQcRule::getSortNo))
                .stream().map(r -> new Rule(r.getCode(), r.getKind(), r.getDocType(), r.getAnchor(), r.getIllState(), r.getHours(),
                        r.getConceptId(), r.getMaxLen(), r.getName(), r.getNameEn())).toList();
        Map<Long, List<Doc>> docMap = new HashMap<>();
        docs.selectList(new LambdaQueryWrapper<EmrDocument>()
                        .select(EmrDocument.class, f -> !f.getColumn().equals("content"))
                        .in(EmrDocument::getAdmissionId, ids).orderByAsc(EmrDocument::getCreatedAt))
                .forEach(d -> docMap.computeIfAbsent(d.getAdmissionId(), k -> new ArrayList<>()).add(new Doc(d.getId(), d.getDocType(),
                        d.getTitle(), d.getStatus(), d.getDeptId(), d.getCreatedAt(), d.getRecordAt(), d.getFirstSubmittedAt(),
                        parse(d.getStructured()))));
        Map<Long, List<Stay>> stayMap = new HashMap<>();
        admissions.stays(ids).forEach((k, v) -> stayMap.put(k, v.stream().map(s -> new Stay(s.deptId(), s.startAt(), s.endAt(), s.reason())).toList()));
        Map<Long, List<Cond>> condMap = new HashMap<>();
        CareLevelProvider p = careLevels.getIfAvailable();
        if (p != null) p.conditions(ids).forEach(c -> condMap.computeIfAbsent(c.admissionId(), k -> new ArrayList<>())
                .add(new Cond(c.itemCode(), c.from(), c.to())));
        LocalDateTime now = LocalDateTime.now();
        int warn = params.getInt("emr.timeWarnHours", 4);
        for (AdmissionVO a : list) {
            Adm adm = new Adm(a.id(), a.status(), a.deptId(), a.wardInAt(), a.dischargedAt(), a.dischargeWay(), a.transferDeptId(), a.transferOutAt());
            out.put(a.id(), evaluate(adm, docMap.getOrDefault(a.id(), List.of()), stayMap.getOrDefault(a.id(), List.of()),
                    condMap.getOrDefault(a.id(), List.of()), rs, now, warn));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, StructuredExtractor.Value> parse(String s) {
        if (s == null || s.isBlank()) return Map.of();
        Map<String, StructuredExtractor.Value> out = new HashMap<>();
        Map<String, Map<String, String>> raw = json.readValue(s, LinkedHashMap.class);
        raw.forEach((k, v) -> out.put(k, new StructuredExtractor.Value(v.get("text"), v.get("code"), v.get("type"))));
        return out;
    }

    static Summary summarize(List<Item> items) {
        int o = 0, l = 0, s = 0, d = 0;
        for (Item i : items) {
            switch (i.state()) {
                case OVERDUE -> o++;
                case LATE -> l++;
                case SOON -> s++;
                case DEFECT -> d++;
                default -> { }
            }
        }
        return new Summary(o, l, s, d);
    }

    // ------------------------------------------------------------------ 计算

    /** 一次住院的全部检查结果：时限项按规则顺序，病程间隔、内容缺陷在后。 */
    static List<Item> evaluate(Adm a, List<Doc> docs, List<Stay> stays, List<Cond> conds, List<Rule> rules, LocalDateTime now, int warnHours) {
        List<Item> out = new ArrayList<>();
        if (a.wardInAt() == null) return out;   // 未入科
        LocalDateTime end = a.dischargedAt();
        List<Transfer> transfers = transfers(a, stays);
        for (Rule r : rules) {
            if (!EmrQcRule.TIME.equals(r.kind()) || r.anchor() == null || r.hours() == null) continue;
            switch (r.anchor()) {
                case "WARD_IN" -> {
                    LocalDateTime deadline = a.wardInAt().plusHours(r.hours());
                    Doc d = "WARD_ROUND".equals(r.docType()) ? firstDone(docs, r.docType()) : first(docs, r.docType());
                    // 住院不足时限即出院、没有查房记录的不要求
                    if (d == null && "WARD_ROUND".equals(r.docType()) && end != null && end.isBefore(deadline)) continue;
                    out.add(time(r, a.wardInAt(), deadline, d, now, warnHours));
                }
                case "TRANSFER_OUT" -> {
                    for (Transfer t : transfers) {
                        Doc d = transferNote(docs, "OUT", t.fromDept(), t.since(), null);
                        out.add(time(r, t.outAt(), t.outAt() == null ? null : t.outAt().plusHours(r.hours()), d, now, warnHours));
                    }
                }
                case "TRANSFER_IN" -> {
                    for (Transfer t : transfers) {
                        if (t.inAt() == null) continue;
                        Doc d = transferNote(docs, "IN", t.toDept(), t.inAt(), null);
                        out.add(time(r, t.inAt(), t.inAt().plusHours(r.hours()), d, now, warnHours));
                    }
                }
                case "DISCHARGE", "DEATH" -> {
                    if (end == null || "DEATH".equals(r.anchor()) != "5".equals(a.dischargeWay())) continue;
                    out.add(time(r, end, end.plusHours(r.hours()), first(docs, r.docType()), now, warnHours));
                }
                default -> { }
            }
        }
        progress(out, docs, conds, rules, end, now, warnHours);
        for (Rule r : rules) {
            if (!EmrQcRule.FIELD.equals(r.kind()) || r.conceptId() == null) continue;
            for (Doc d : docs) {
                if (!r.docType().equals(d.docType()) || d.firstSubmittedAt() == null) continue;
                StructuredExtractor.Value v = d.structured().get(r.conceptId());
                String text = v == null ? "" : (v.text() == null || v.text().isBlank() ? (v.code() == null ? "" : v.code()) : v.text()).trim();
                int len = text.codePointCount(0, text.length());
                if (len == 0 || (r.maxLen() != null && len > r.maxLen()))
                    out.add(new Item(r.code(), r.kind(), r.docType(), r.name(), r.nameEn(), null, null, null, DEFECT, null, null, null,
                            d.id(), d.title(), d.status(), r.conceptId(), len, r.maxLen()));
            }
        }
        return out;
    }

    private static Item time(Rule r, LocalDateTime anchorAt, LocalDateTime deadline, Doc d, LocalDateTime now, int warnHours) {
        LocalDateTime done = d == null ? null : d.firstSubmittedAt();
        return new Item(r.code(), r.kind(), r.docType(), r.name(), r.nameEn(), r.anchor(), r.illState(), r.hours(),
                state(deadline, done, now, warnHours), anchorAt, deadline, done, d == null ? null : d.id(), d == null ? null : d.title(),
                d == null ? null : d.status(), null, null, null);
    }

    /** 完成了看是否超时；未完成看是否已过截止、是否即将到期（没有截止时间 = 须在事件前完成，按即将到期提示）。 */
    static String state(LocalDateTime deadline, LocalDateTime done, LocalDateTime now, int warnHours) {
        if (done != null) return deadline == null || !done.isAfter(deadline) ? DONE : LATE;
        if (deadline == null) return SOON;
        if (now.isAfter(deadline)) return OVERDUE;
        return Duration.between(now, deadline).toMinutes() <= warnHours * 60L ? SOON : DUE;
    }

    private static Doc first(List<Doc> docs, String type) {
        return docs.stream().filter(d -> type.equals(d.docType())).findFirst().orElse(null);
    }

    /** 最早完成的一份（没有完成的取最早的草稿）。 */
    private static Doc firstDone(List<Doc> docs, String type) {
        return docs.stream().filter(d -> type.equals(d.docType()) && d.firstSubmittedAt() != null)
                .min(Comparator.comparing(Doc::firstSubmittedAt)).orElseGet(() -> first(docs, type));
    }

    /** 转科：fromDept 转出科室、since 患者到转出科室的时间、outAt 转出时间（计划转科尚未转出时为空）、inAt 转入接收时间（未接收为空）。 */
    record Transfer(Long fromDept, Long toDept, LocalDateTime since, LocalDateTime outAt, LocalDateTime inAt) {}

    static List<Transfer> transfers(Adm a, List<Stay> stays) {
        List<Transfer> out = new ArrayList<>();
        for (int i = 1; i < stays.size(); i++) {
            Stay s = stays.get(i);
            if (!"TRANSFER".equals(s.reason())) continue;
            Stay prev = stays.get(i - 1);
            out.add(new Transfer(prev.deptId(), s.deptId(), deptSince(stays, i - 1), prev.endAt() == null ? s.startAt() : prev.endAt(), s.startAt()));
        }
        int last = stays.size() - 1;
        LocalDateTime since = last < 0 ? a.wardInAt() : deptSince(stays, last);
        if ("TRANSFERRING".equals(a.status()) && a.transferOutAt() != null)
            out.add(new Transfer(a.deptId(), a.transferDeptId(), since, a.transferOutAt(), null));
        else if ("IN_WARD".equals(a.status()) && a.transferDeptId() != null)   // 转科医嘱已生效、尚未转出
            out.add(new Transfer(a.deptId(), a.transferDeptId(), since, null, null));
        return out;
    }

    /** 第 i 段床位所在科室的开始时间（同一科室内换床不算）。 */
    private static LocalDateTime deptSince(List<Stay> stays, int i) {
        int j = i;
        while (j > 0 && Objects.equals(stays.get(j - 1).deptId(), stays.get(i).deptId()) && !"TRANSFER".equals(stays.get(j).reason())) j--;
        return stays.get(j).startAt();
    }

    private static Doc transferNote(List<Doc> docs, String type, Long deptId, LocalDateTime since, LocalDateTime until) {
        return docs.stream().filter(d -> "TRANSFER_NOTE".equals(d.docType()) && Objects.equals(deptId, d.deptId()))
                .filter(d -> { var v = d.structured().get("TRANSFER_TYPE"); return v != null && type.equals(v.code()); })
                .filter(d -> since == null || !d.createdAt().isBefore(since))
                .filter(d -> until == null || !d.createdAt().isAfter(until))
                .min(Comparator.comparing((Doc d) -> d.firstSubmittedAt() == null ? LocalDateTime.MAX : d.firstSubmittedAt())
                        .thenComparing(Doc::createdAt))
                .orElse(null);
    }

    /**
     * 病程间隔：从首次病程记录起，相邻两次病程记录（按记录时间）的间隔不超过病情对应的时限。
     * 截止时间 = 上次记录 + 当时病情的时限；间隔内病情加重的，按加重时间 + 新病情时限取较早者。
     */
    static void progress(List<Item> out, List<Doc> docs, List<Cond> conds, List<Rule> rules, LocalDateTime end, LocalDateTime now, int warnHours) {
        Map<String, Rule> byState = new HashMap<>();
        for (Rule r : rules)
            if (EmrQcRule.TIME.equals(r.kind()) && "PROGRESS".equals(r.anchor()) && r.illState() != null && r.hours() != null) byState.put(r.illState(), r);
        if (byState.isEmpty()) return;
        List<Doc> notes = docs.stream().filter(d -> PROGRESS_TYPES.contains(d.docType()) && d.firstSubmittedAt() != null)
                .sorted(Comparator.comparing(EmrQcService::noteAt)).toList();
        Doc firstCourse = notes.stream().filter(d -> "FIRST_COURSE".equals(d.docType())).findFirst().orElse(null);
        if (firstCourse == null) return;   // 首次病程未完成由首次病程时限提示
        LocalDateTime prev = noteAt(firstCourse);
        for (Doc n : notes) {
            LocalDateTime t = noteAt(n);
            if (!t.isAfter(prev)) continue;
            if (end != null && t.isAfter(end)) break;
            Due d = due(prev, conds, byState);
            if (d != null && t.isAfter(d.at()))
                out.add(new Item(d.rule().code(), d.rule().kind(), "DAILY_COURSE", d.rule().name(), d.rule().nameEn(), "PROGRESS",
                        d.rule().illState(), d.rule().hours(), LATE, prev, d.at(), t, n.id(), n.title(), n.status(), null, null, null));
            prev = t;
        }
        Due d = due(prev, conds, byState);
        if (d == null) return;
        String st;
        if (end != null) {
            if (!d.at().isBefore(end)) return;   // 出院前没到下一次截止
            st = OVERDUE;
        } else st = state(d.at(), null, now, warnHours);
        out.add(new Item(d.rule().code(), d.rule().kind(), "DAILY_COURSE", d.rule().name(), d.rule().nameEn(), "PROGRESS", d.rule().illState(),
                d.rule().hours(), st, prev, d.at(), null, null, null, null, null, null, null));
    }

    private static LocalDateTime noteAt(Doc d) { return d.recordAt() != null ? d.recordAt() : d.firstSubmittedAt(); }

    record Due(LocalDateTime at, Rule rule) {}

    static Due due(LocalDateTime prev, List<Cond> conds, Map<String, Rule> byState) {
        Rule r0 = ruleFor(stateAt(conds, prev), byState);
        LocalDateTime at = r0 == null ? null : prev.plusHours(r0.hours());
        Rule used = r0;
        for (Cond c : conds.stream().sorted(Comparator.comparing(Cond::from)).toList()) {
            if (!c.from().isAfter(prev) || (at != null && !c.from().isBefore(at))) continue;
            Rule r = ruleFor(c.state(), byState);
            if (r == null) continue;
            LocalDateTime cand = c.from().plusHours(r.hours());
            if (at == null || cand.isBefore(at)) { at = cand; used = r; }
        }
        return at == null ? null : new Due(at, used);
    }

    /** 时刻 t 的病情：病危优先于病重，没有有效病情医嘱 = 病情稳定。 */
    static String stateAt(List<Cond> conds, LocalDateTime t) {
        boolean critical = false, serious = false;
        for (Cond c : conds) {
            if (c.from().isAfter(t) || (c.to() != null && !c.to().isAfter(t))) continue;
            if (CRITICAL.equals(c.state())) critical = true;
            if (SERIOUS.equals(c.state())) serious = true;
        }
        return critical ? CRITICAL : serious ? SERIOUS : STABLE;
    }

    /** 病情对应的规则；该病情规则停用时按病情稳定。 */
    private static Rule ruleFor(String state, Map<String, Rule> byState) {
        Rule r = byState.get(state);
        return r != null ? r : byState.get(STABLE);
    }
}
