package com.his.nursing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.ipd.AdmissionService;
import com.his.ipd.IpdEntities.Admission;
import com.his.ipd.IpdEntities.BedStay;
import com.his.nursing.NursingEntities.AssessRule;
import com.his.nursing.NursingEntities.Assessment;
import com.his.nursing.NursingScales.Item;
import com.his.nursing.NursingScales.Level;
import com.his.nursing.NursingScales.Scale;
import com.his.org.Staff;
import com.his.org.StaffService;
import com.his.security.CurrentUser;
import com.his.system.service.ParamService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 护理评估：入院护理评估单 + 自理能力（Barthel）、压力性损伤（Braden）、跌倒（Morse）、疼痛（NRS / 面部表情）。
 * <p>
 * 到期规则：入科后 {@code nur.initialAssessHours}（默认 24）小时内完成入院评估单和四个风险量表；转入新病区后四个量表在同样时限内重评；
 * 之后按最近一次评估的风险等级复评（nur_assess_rule.reassess_hours，保存时算出 next_due_at）。到期前 {@code nur.assessWarnHours}
 * 小时提示"待评估"，过时为"已超时"。达到规则要求的风险等级必须选择或填写护理措施。记录人本人 24 小时内可修改，作废须写原因。
 */
@Service
public class AssessmentService {
    static final Set<String> TRIGGERS = Set.of("ADMISSION", "ROUTINE", "TRANSFER_IN", "CHANGE", "POST_OP", "INTERVENTION", "DISCHARGE");
    static final Set<String> CONSCIOUSNESS = Set.of("CLEAR", "DROWSY", "CONFUSED", "STUPOR", "COMA");
    static final Set<String> PAIN_TOOLS = Set.of("NRS", "FACES");
    private static final int EDIT_HOURS = 24;
    /** 入院评估单允许的字段：字符串 / 字符串列表 / 数值。 */
    private static final Set<String> ADM_CODES = Set.of("admitMode", "consciousness", "appetite", "sleep", "urine", "stool", "mood");
    private static final Set<String> ADM_LISTS = Set.of("communication", "skin", "tubes", "habits", "education");
    private static final Set<String> ADM_TEXTS = Set.of("allergyNote", "skinNote", "note");
    private static final Map<String, double[]> ADM_NUMBERS = new LinkedHashMap<>();
    static {
        ADM_NUMBERS.put("temperature", new double[]{34, 43});
        ADM_NUMBERS.put("pulse", new double[]{20, 250});
        ADM_NUMBERS.put("respiration", new double[]{5, 80});
        ADM_NUMBERS.put("bpSys", new double[]{30, 300});
        ADM_NUMBERS.put("bpDia", new double[]{20, 200});
        ADM_NUMBERS.put("height", new double[]{20, 250});
        ADM_NUMBERS.put("weight", new double[]{0.5, 300});
    }

    private final NursingEntities.AssessmentMapper assessments;
    private final NursingEntities.AssessRuleMapper rules;
    private final AdmissionService admissions;
    private final StaffService staff;
    private final ParamService params;
    private final JsonMapper json;

    public AssessmentService(NursingEntities.AssessmentMapper assessments, NursingEntities.AssessRuleMapper rules, AdmissionService admissions,
                             StaffService staff, ParamService params, JsonMapper json) {
        this.assessments = assessments; this.rules = rules; this.admissions = admissions; this.staff = staff; this.params = params; this.json = json;
    }

    // ------------------------------------------------------------------ 数据结构

    public record LevelVO(String code, String name, String nameEn, int min, int max, int risk, Integer reassessHours, boolean measureRequired) {}
    public record ScaleVO(String code, String name, String nameEn, int minScore, int maxScore, List<Item> items, List<LevelVO> levels, String measureDict) {}

    public record AssessForm(String scaleCode, String trigger, LocalDateTime assessAt, Map<String, Integer> answers, Map<String, Object> extra,
                             List<String> measures, String measureNote) {}

    /** 入院评估：评估单 + 同时完成的风险量表（触发原因均为入院）。 */
    public record AdmissionForm(LocalDateTime assessAt, Map<String, Object> extra, List<AssessForm> scales) {}

    public record AssessVO(Long id, Long admissionId, String scaleCode, String trigger, LocalDateTime assessAt, BigDecimal score, String levelCode,
                           Integer risk, Map<String, Integer> answers, Map<String, Object> extra, List<String> measures, String measureNote,
                           LocalDateTime nextDueAt, Long nurseId, String nurseName, String status, String voidReason, String voidedName,
                           LocalDateTime voidedAt, LocalDateTime createdAt, boolean editable) {}

    /**
     * 某量表的当前状态。state：OVERDUE 已超时 / DUE 即将到期 / PLANNED 已计划 / DONE 不需要再评估。
     * reason：INITIAL 入科首次 / TRANSFER_IN 转入重评 / REASSESS 按风险等级复评。
     */
    public record ScaleState(String scaleCode, Long lastId, LocalDateTime lastAt, BigDecimal score, String levelCode, Integer risk,
                             LocalDateTime dueAt, String state, String reason) {}

    public record WardRow(AdmissionService.AdmissionVO admission, List<ScaleState> scales, int overdue, int due) {}

    public record PatientAssess(boolean active, List<ScaleState> scales, List<AssessVO> items) {}

    public record RuleForm(String scaleCode, String levelCode, Integer reassessHours, Boolean measureRequired) {}

    // ------------------------------------------------------------------ 量表与规则

    public List<ScaleVO> scales() {
        Map<String, AssessRule> rs = ruleMap();
        return NursingScales.all().stream().map(s -> new ScaleVO(s.code(), s.name(), s.nameEn(), s.minScore(), s.maxScore(), s.items(),
                s.levels().stream().map(l -> {
                    AssessRule r = rs.get(s.code() + ":" + l.code());
                    return new LevelVO(l.code(), l.name(), l.nameEn(), l.min(), l.max(), l.risk(), r == null ? null : r.getReassessHours(),
                            r != null && Integer.valueOf(1).equals(r.getMeasureRequired()));
                }).toList(), s.measureDict())).toList();
    }

    @Transactional
    public List<ScaleVO> saveRules(List<RuleForm> list) {
        Map<String, AssessRule> rs = ruleMap();
        for (RuleForm f : list == null ? List.<RuleForm>of() : list) {
            Scale s = NursingScales.get(f.scaleCode());
            if (s == null || s.levels().stream().noneMatch(l -> l.code().equals(f.levelCode()))) throw new BizException("nur.assess.unknownScale");
            if (f.reassessHours() != null && (f.reassessHours() < 1 || f.reassessHours() > 720)) throw new BizException("nur.assess.ruleInvalid");
            AssessRule r = rs.get(f.scaleCode() + ":" + f.levelCode());
            boolean isNew = r == null;
            if (isNew) {
                r = new AssessRule();
                r.setScaleCode(f.scaleCode());
                r.setLevelCode(f.levelCode());
                r.setVersion(0);
            }
            r.setReassessHours(f.reassessHours());
            r.setMeasureRequired(Boolean.TRUE.equals(f.measureRequired()) ? 1 : 0);
            if (isNew) rules.insert(r);
            else if (rules.updateById(r) != 1) throw new BizException("error.concurrentUpdate");
        }
        return scales();
    }

    private Map<String, AssessRule> ruleMap() {
        return rules.selectList(new LambdaQueryWrapper<>()).stream()
                .collect(Collectors.toMap(r -> r.getScaleCode() + ":" + r.getLevelCode(), r -> r, (a, b) -> a));
    }

    // ------------------------------------------------------------------ 查询

    /** 患者的评估记录（新的在前）+ 各量表当前状态。 */
    public PatientAssess forAdmission(Long admissionId, boolean includeVoided) {
        admissions.orderContext(admissionId);
        AdmissionService.AdmissionVO a = admissions.view(admissionId);
        LambdaQueryWrapper<Assessment> w = new LambdaQueryWrapper<Assessment>().eq(Assessment::getAdmissionId, admissionId)
                .orderByDesc(Assessment::getAssessAt).orderByDesc(Assessment::getCreatedAt);
        if (!includeVoided) w.eq(Assessment::getStatus, Assessment.NORMAL);
        List<Assessment> rows = assessments.selectList(w);
        Long sid = CurrentUser.get().staffId();
        boolean active = Admission.IN_WARD.equals(a.status());
        List<Assessment> normal = rows.stream().filter(r -> Assessment.NORMAL.equals(r.getStatus())).toList();
        List<ScaleState> states = states(a, normal, transferIns(List.of(a.id())).get(a.id()), active, LocalDateTime.now());
        return new PatientAssess(active, states, rows.stream().map(r -> toVO(r, sid)).toList());
    }

    /** 病区在科患者的评估一览（按床号），床位卡的风险标识也用它。 */
    public List<WardRow> ward(Long wardId) {
        List<AdmissionService.AdmissionVO> inWard = admissions.inWard(wardId);
        if (inWard.isEmpty()) return List.of();
        List<Long> ids = inWard.stream().map(AdmissionService.AdmissionVO::id).toList();
        Map<Long, List<Assessment>> byAdm = assessments.selectList(new LambdaQueryWrapper<Assessment>().in(Assessment::getAdmissionId, ids)
                        .eq(Assessment::getStatus, Assessment.NORMAL).orderByDesc(Assessment::getAssessAt).orderByDesc(Assessment::getCreatedAt))
                .stream().collect(Collectors.groupingBy(Assessment::getAdmissionId));
        Map<Long, LocalDateTime> tin = transferIns(ids);
        LocalDateTime now = LocalDateTime.now();
        return inWard.stream().map(a -> {
            List<ScaleState> st = states(a, byAdm.getOrDefault(a.id(), List.of()), tin.get(a.id()), true, now);
            return new WardRow(a, st, (int) st.stream().filter(x -> "OVERDUE".equals(x.state())).count(),
                    (int) st.stream().filter(x -> "DUE".equals(x.state())).count());
        }).toList();
    }

    private List<ScaleState> states(AdmissionService.AdmissionVO a, List<Assessment> normalDesc, LocalDateTime transferIn, boolean active,
                                    LocalDateTime now) {
        int initial = params.getInt("nur.initialAssessHours", 24), warn = params.getInt("nur.assessWarnHours", 4);
        LocalDateTime wardIn = a.wardInAt() != null ? a.wardInAt() : a.admittedAt();
        List<ScaleState> out = new ArrayList<>();
        for (String code : NursingScales.ALL) {
            Assessment last = normalDesc.stream().filter(x -> code.equals(x.getScaleCode())).findFirst().orElse(null);
            out.add(state(code, last, wardIn, transferIn, active, now, initial, warn));
        }
        return out;
    }

    /** 单个量表的状态（纯计算，便于单元测试）。 */
    static ScaleState state(String code, Assessment last, LocalDateTime wardIn, LocalDateTime transferIn, boolean active, LocalDateTime now,
                            int initialHours, int warnHours) {
        boolean admission = NursingScales.ADMISSION.equals(code);
        LocalDateTime due = null;
        String reason = null;
        if (active) {
            if (last == null) {
                boolean afterTransfer = !admission && transferIn != null && (wardIn == null || !wardIn.isAfter(transferIn));
                LocalDateTime anchor = afterTransfer ? transferIn : wardIn;
                if (anchor != null) { due = anchor.plusHours(initialHours); reason = afterTransfer ? "TRANSFER_IN" : "INITIAL"; }
            } else if (!admission && transferIn != null && last.getAssessAt().isBefore(transferIn)) {
                due = transferIn.plusHours(initialHours);
                reason = "TRANSFER_IN";
            } else if (!admission && last.getNextDueAt() != null) {
                due = last.getNextDueAt();
                reason = "REASSESS";
            }
        }
        String st = due == null ? "DONE" : now.isAfter(due) ? "OVERDUE" : !now.isBefore(due.minusHours(warnHours)) ? "DUE" : "PLANNED";
        Integer risk = null;
        if (last != null && last.getLevelCode() != null) {
            Scale s = NursingScales.get(code);
            risk = s.levels().stream().filter(l -> l.code().equals(last.getLevelCode())).map(Level::risk).findFirst().orElse(null);
        }
        return new ScaleState(code, last == null ? null : last.getId(), last == null ? null : last.getAssessAt(), last == null ? null : last.getScore(),
                last == null ? null : last.getLevelCode(), risk, due, st, reason);
    }

    /** 最近一次转入当前病区的时间（没有转科返回空）。 */
    private Map<Long, LocalDateTime> transferIns(List<Long> ids) {
        Map<Long, LocalDateTime> out = new HashMap<>();
        admissions.stays(ids).forEach((k, v) -> v.stream().filter(s -> BedStay.TRANSFER.equals(s.reason())).map(AdmissionService.StayVO::startAt)
                .max(Comparator.naturalOrder()).ifPresent(t -> out.put(k, t)));
        return out;
    }

    // ------------------------------------------------------------------ 录入

    @Transactional
    public AssessVO create(Long admissionId, AssessForm f) {
        AdmissionService.OrderContext ctx = writable(admissionId);
        AdmissionService.AdmissionVO a = admissions.view(admissionId);
        Staff me = me();
        Scale s = scale(f == null ? null : f.scaleCode());
        if (NursingScales.ADMISSION.equals(s.code())) ensureNoAdmission(admissionId);
        Assessment x = newRow(ctx, me);
        apply(x, s, f, a, ruleMap());
        assessments.insert(x);
        return toVO(assessments.selectById(x.getId()), me.getId());
    }

    /** 入院评估：评估单与选中的风险量表一起保存。 */
    @Transactional
    public List<AssessVO> createAdmission(Long admissionId, AdmissionForm f) {
        AdmissionService.OrderContext ctx = writable(admissionId);
        AdmissionService.AdmissionVO a = admissions.view(admissionId);
        Staff me = me();
        if (f == null) throw new BizException("nur.assess.timeRequired");
        ensureNoAdmission(admissionId);
        Map<String, AssessRule> rs = ruleMap();
        List<Assessment> rows = new ArrayList<>();
        Assessment adm = newRow(ctx, me);
        apply(adm, scale(NursingScales.ADMISSION), new AssessForm(NursingScales.ADMISSION, "ADMISSION", f.assessAt(), null, f.extra(), null, null), a, rs);
        rows.add(adm);
        Set<String> seen = new HashSet<>();
        for (AssessForm sf : f.scales() == null ? List.<AssessForm>of() : f.scales()) {
            Scale s = scale(sf.scaleCode());
            if (NursingScales.ADMISSION.equals(s.code()) || !seen.add(s.code())) throw new BizException("nur.assess.duplicateScale");
            Assessment x = newRow(ctx, me);
            apply(x, s, new AssessForm(s.code(), "ADMISSION", sf.assessAt() != null ? sf.assessAt() : f.assessAt(), sf.answers(), sf.extra(),
                    sf.measures(), sf.measureNote()), a, rs);
            rows.add(x);
        }
        rows.forEach(assessments::insert);
        return rows.stream().map(r -> toVO(assessments.selectById(r.getId()), me.getId())).toList();
    }

    @Transactional
    public AssessVO update(Long id, AssessForm f) {
        Assessment x = get(id);
        writable(x.getAdmissionId());
        AdmissionService.AdmissionVO a = admissions.view(x.getAdmissionId());
        Staff me = me();
        if (!editable(x, me.getId())) throw new BizException("nur.assess.notEditable", EDIT_HOURS);
        Scale s = scale(x.getScaleCode());
        String trigger = f == null || f.trigger() == null || f.trigger().isBlank() ? x.getTriggerCode() : f.trigger();
        apply(x, s, f == null ? null : new AssessForm(s.code(), trigger, f.assessAt(), f.answers(), f.extra(), f.measures(), f.measureNote()), a, ruleMap());
        if (assessments.updateById(x) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(assessments.selectById(id), me.getId());
    }

    @Transactional
    public AssessVO voidIt(Long id, String reason) {
        Assessment x = get(id);
        writable(x.getAdmissionId());
        String why = reason == null ? "" : reason.trim();
        if (why.isEmpty()) throw new BizException("ipo.reasonRequired");
        if (why.length() > 200) why = why.substring(0, 200);
        if (!Assessment.NORMAL.equals(x.getStatus())) throw new BizException("nur.assess.voided");
        Staff me = me();
        x.setStatus(Assessment.VOIDED);
        x.setVoidReason(why);
        x.setVoidedBy(me.getId());
        x.setVoidedName(me.getName());
        x.setVoidedAt(LocalDateTime.now());
        if (assessments.updateById(x) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(assessments.selectById(id), me.getId());
    }

    // ------------------------------------------------------------------ 校验与计算

    private void ensureNoAdmission(Long admissionId) {
        if (assessments.selectCount(new LambdaQueryWrapper<Assessment>().eq(Assessment::getAdmissionId, admissionId)
                .eq(Assessment::getScaleCode, NursingScales.ADMISSION).eq(Assessment::getStatus, Assessment.NORMAL)) > 0)
            throw new BizException("nur.assess.admissionExists");
    }

    private Assessment newRow(AdmissionService.OrderContext ctx, Staff me) {
        Assessment x = new Assessment();
        x.setAdmissionId(ctx.id());
        x.setPatientId(ctx.patientId());
        x.setWardId(ctx.wardId());
        x.setNurseId(me.getId());
        x.setNurseName(me.getName());
        x.setStatus(Assessment.NORMAL);
        x.setVersion(0);
        return x;
    }

    private void apply(Assessment x, Scale s, AssessForm f, AdmissionService.AdmissionVO a, Map<String, AssessRule> rs) {
        if (f == null || f.assessAt() == null) throw new BizException("nur.assess.timeRequired");
        LocalDateTime at = f.assessAt().truncatedTo(ChronoUnit.MINUTES);
        if (at.isAfter(LocalDateTime.now().plusMinutes(10))) throw new BizException("nur.futureTime");
        if (a.admittedAt() != null && at.isBefore(a.admittedAt().truncatedTo(ChronoUnit.MINUTES))) throw new BizException("nur.assess.beforeAdmission");
        boolean admission = NursingScales.ADMISSION.equals(s.code());
        String trigger = admission ? "ADMISSION" : f.trigger() == null || f.trigger().isBlank() ? "ROUTINE" : f.trigger();
        if (!TRIGGERS.contains(trigger)) throw new BizException("nur.assess.badTrigger");
        x.setScaleCode(s.code());
        x.setTriggerCode(trigger);
        x.setAssessAt(at);
        if (admission) {
            x.setScore(null);
            x.setLevelCode(null);
            x.setAnswers(null);
            x.setExtra(write(admissionExtra(f.extra())));
            x.setMeasures(null);
            x.setMeasureNote(null);
            x.setNextDueAt(null);
            return;
        }
        Map<String, Integer> ans = new LinkedHashMap<>();
        int total = 0;
        for (Item it : s.items()) {
            Integer v = f.answers() == null ? null : f.answers().get(it.code());
            if (v == null) throw new BizException("nur.assess.incomplete");
            if (!it.accepts(v)) throw new BizException("nur.assess.badValue", it.code());
            ans.put(it.code(), v);
            total += v;
        }
        Level lv = s.level(total);
        if (lv == null) throw new BizException("nur.assess.badValue", s.code());
        Map<String, Object> extra = null;
        if (NursingScales.PAIN.equals(s.code())) extra = painExtra(f.extra(), total);
        List<String> ms = s.measureDict() == null ? List.of() : codes(f.measures(), 12);
        String note = s.measureDict() == null ? null : text(f.measureNote(), 500);
        AssessRule rule = rs.get(s.code() + ":" + lv.code());
        if (rule != null && Integer.valueOf(1).equals(rule.getMeasureRequired()) && ms.isEmpty() && note == null)
            throw new BizException("nur.assess.measureRequired");
        x.setScore(BigDecimal.valueOf(total).setScale(1));
        x.setLevelCode(lv.code());
        x.setAnswers(write(ans));
        x.setExtra(extra == null ? null : write(extra));
        x.setMeasures(ms.isEmpty() ? null : String.join(",", ms));
        x.setMeasureNote(note);
        x.setNextDueAt(rule == null || rule.getReassessHours() == null ? null : at.plusHours(rule.getReassessHours()));
    }

    private static Map<String, Object> painExtra(Map<String, Object> in, int score) {
        Map<String, Object> src = in == null ? Map.of() : in;
        String tool = src.get("tool") == null || String.valueOf(src.get("tool")).isBlank() ? "NRS" : String.valueOf(src.get("tool"));
        if (!PAIN_TOOLS.contains(tool)) throw new BizException("nur.badValue", "tool");
        if ("FACES".equals(tool) && score % 2 != 0) throw new BizException("nur.assess.facesEven");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tool", tool);
        String loc = text(src.get("location"), 50);
        if (loc != null) out.put("location", loc);
        List<String> nature = codes(src.get("nature"), 10);
        if (!nature.isEmpty()) out.put("nature", nature);
        return out;
    }

    private static Map<String, Object> admissionExtra(Map<String, Object> in) {
        Map<String, Object> src = in == null ? Map.of() : in;
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : ADM_CODES) { String v = text(src.get(k), 20); if (v != null) out.put(k, v); }
        for (String k : ADM_LISTS) { List<String> v = codes(src.get(k), 20); if (!v.isEmpty()) out.put(k, v); }
        for (String k : ADM_TEXTS) { String v = text(src.get(k), "note".equals(k) ? 1000 : 200); if (v != null) out.put(k, v); }
        for (Map.Entry<String, double[]> e : ADM_NUMBERS.entrySet()) {
            Object v = src.get(e.getKey());
            if (v == null || String.valueOf(v).isBlank()) continue;
            BigDecimal d;
            try { d = new BigDecimal(String.valueOf(v)); } catch (NumberFormatException ex) { throw new BizException("nur.badValue", e.getKey()); }
            NursingService.range(e.getKey(), d, e.getValue()[0], e.getValue()[1]);
            out.put(e.getKey(), d.stripTrailingZeros().scale() <= 0 ? (Object) d.intValue() : d);
        }
        if (!out.containsKey("admitMode")) throw new BizException("nur.assess.admitModeRequired");
        if (!CONSCIOUSNESS.contains(String.valueOf(out.get("consciousness")))) throw new BizException("nur.assess.consciousnessRequired");
        if (out.containsKey("bpSys") != out.containsKey("bpDia")) throw new BizException("nur.bpPair");
        if (out.containsKey("bpSys") && ((Number) out.get("bpSys")).doubleValue() <= ((Number) out.get("bpDia")).doubleValue())
            throw new BizException("nur.bpOrder");
        return out;
    }

    private static String text(Object v, int max) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }

    /** 字典编码列表（去重、去空，每个不超过 20 字符）。 */
    private static List<String> codes(Object v, int maxCount) {
        if (!(v instanceof Collection<?> c)) return List.of();
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (Object o : c) {
            String s = text(o, 20);
            if (s != null) out.add(s);
        }
        if (out.size() > maxCount) throw new BizException("nur.assess.tooLong");
        return List.copyOf(out);
    }

    private String write(Object o) {
        String s = json.writeValueAsString(o);
        if (s.length() > 4000) throw new BizException("nur.assess.tooLong");
        return s;
    }

    @SuppressWarnings("unchecked")
    private <T> Map<String, T> read(String s) {
        if (s == null || s.isBlank()) return null;
        try { return json.readValue(s, LinkedHashMap.class); } catch (Exception e) { return null; }
    }

    private static Scale scale(String code) {
        Scale s = NursingScales.get(code);
        if (s == null) throw new BizException("nur.assess.unknownScale");
        return s;
    }

    private AdmissionService.OrderContext writable(Long admissionId) {
        if (admissionId == null) throw BizException.notFound("admission");
        AdmissionService.OrderContext ctx = admissions.orderContext(admissionId);
        if (!Admission.IN_WARD.equals(ctx.status()) && !Admission.DISCHARGED.equals(ctx.status()))
            throw new BizException("nur.notWritable", ctx.admissionNo());
        return ctx;
    }

    private Assessment get(Long id) {
        Assessment x = id == null ? null : assessments.selectById(id);
        if (x == null) throw BizException.notFound("assessment");
        return x;
    }

    private Staff me() {
        Long sid = CurrentUser.get().staffId();
        if (sid == null) throw new BizException(HttpStatus.FORBIDDEN, "opd.notDoctor");
        return staff.get(sid);
    }

    private static boolean editable(Assessment x, Long staffId) {
        return Assessment.NORMAL.equals(x.getStatus()) && staffId != null && staffId.equals(x.getNurseId())
                && x.getCreatedAt() != null && x.getCreatedAt().isAfter(LocalDateTime.now().minusHours(EDIT_HOURS));
    }

    private AssessVO toVO(Assessment x, Long staffId) {
        Integer risk = null;
        Scale s = NursingScales.get(x.getScaleCode());
        if (s != null && x.getLevelCode() != null)
            risk = s.levels().stream().filter(l -> l.code().equals(x.getLevelCode())).map(Level::risk).findFirst().orElse(null);
        List<String> ms = x.getMeasures() == null || x.getMeasures().isBlank() ? List.of() : List.of(x.getMeasures().split(","));
        return new AssessVO(x.getId(), x.getAdmissionId(), x.getScaleCode(), x.getTriggerCode(), x.getAssessAt(), x.getScore(), x.getLevelCode(), risk,
                read(x.getAnswers()), read(x.getExtra()), ms, x.getMeasureNote(), x.getNextDueAt(), x.getNurseId(), x.getNurseName(), x.getStatus(),
                x.getVoidReason(), x.getVoidedName(), x.getVoidedAt(), x.getCreatedAt(), editable(x, staffId));
    }
}
