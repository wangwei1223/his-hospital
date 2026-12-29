package com.his.patient;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.catalog.CodeMapService;
import com.his.common.exception.BizException;
import com.his.patient.PatientDtos.*;
import com.his.security.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * 病史：既往疾病、手术、外伤、输血、家族史、传染病、预防接种（多条），个人史、婚育史、月经史（每人一份）。
 * <p>含传染病等隐私信息，查看与维护单独授权（patient:history / patient:history:edit）。
 * 变更留痕只记录类别，不把病名写进档案变更记录（该记录对所有可查患者的人可见）。
 * <p>只依赖本模块的表（不注入 PatientService），以便同时作为合并监听器而不形成循环依赖。
 */
@Service
public class PatientHealthService implements PatientMergeListener {
    public static final List<String> CATEGORIES =
            List.of("DISEASE", "SURGERY", "TRAUMA", "TRANSFUSION", "FAMILY", "INFECTIOUS", "VACCINATION");
    static final Set<String> CODED = Set.of("DISEASE", "SURGERY", "FAMILY");
    static final Set<String> RELATIONS = Set.of("FATHER", "MOTHER", "SIBLING", "CHILD", "GRANDPARENT", "OTHER");

    private final PatientMappers.PatientMapper patients;
    private final PatientMappers.HistoryMapper history;
    private final PatientMappers.HealthProfileMapper profiles;
    private final PatientMappers.ChangeLogMapper changes;
    private final CodeMapService codeMaps;

    public PatientHealthService(PatientMappers.PatientMapper patients, PatientMappers.HistoryMapper history,
                                PatientMappers.HealthProfileMapper profiles, PatientMappers.ChangeLogMapper changes, CodeMapService codeMaps) {
        this.patients = patients; this.history = history; this.profiles = profiles; this.changes = changes; this.codeMaps = codeMaps;
    }

    private Patient patient(Long id, boolean forWrite) {
        Patient p = patients.selectById(id);
        if (p == null) throw BizException.notFound("patient");
        if (forWrite && p.getMergedIntoId() != null) throw new BizException("patient.merged");
        return p;
    }

    public HealthVO get(Long patientId) {
        patient(patientId, false);
        HealthProfile pr = profile(patientId);
        return new HealthVO(withStdCodes(entries(patientId, null)), pr, denied(pr));
    }

    /** 关联了诊断 / 手术字典的条目带出标准编码（ICD），便于列表直接显示。 */
    private List<PatientHistory> withStdCodes(List<PatientHistory> list) {
        Map<String, List<String>> byType = new HashMap<>();
        for (PatientHistory h : list)
            if (h.getItemCode() != null && CODED.contains(h.getCategory()))
                byType.computeIfAbsent(stdType(h.getCategory()), k -> new ArrayList<>()).add(h.getItemCode());
        Map<String, Map<String, String>> codes = new HashMap<>();
        byType.forEach((type, ids) -> codes.put(type, codeMaps.standardCodes(type, ids)));
        for (PatientHistory h : list)
            if (h.getItemCode() != null && CODED.contains(h.getCategory()))
                h.setStdCode(codes.getOrDefault(stdType(h.getCategory()), Map.of()).get(h.getItemCode()));
        return list;
    }

    private static String stdType(String category) { return "SURGERY".equals(category) ? "PROCEDURE" : "DIAGNOSIS"; }

    private List<PatientHistory> entries(Long patientId, String category) {
        return history.selectList(new LambdaQueryWrapper<PatientHistory>().eq(PatientHistory::getPatientId, patientId)
                .eq(category != null, PatientHistory::getCategory, category)
                .orderByAsc(PatientHistory::getCategory).orderByAsc(PatientHistory::getOccurTime).orderByAsc(PatientHistory::getCreatedAt));
    }

    private HealthProfile profile(Long patientId) {
        return profiles.selectOne(new LambdaQueryWrapper<HealthProfile>().eq(HealthProfile::getPatientId, patientId));
    }

    private static List<String> denied(HealthProfile pr) {
        if (pr == null || pr.getDenied() == null || pr.getDenied().isBlank()) return List.of();
        return Arrays.stream(pr.getDenied().split(",")).filter(CATEGORIES::contains).toList();
    }

    /** 取或建档案的个人史记录（先读后改）。 */
    private HealthProfile profileForWrite(Long patientId) {
        HealthProfile pr = profile(patientId);
        if (pr != null) return pr;
        pr = new HealthProfile();
        pr.setPatientId(patientId);
        pr.setMenopause(0);
        profiles.insert(pr);
        return profile(patientId);
    }

    // ------------------------------------------------------------------ 病史条目

    @Transactional
    public PatientHistory add(Long patientId, HistoryForm f) {
        patient(patientId, true);
        PatientHistory h = new PatientHistory();
        h.setPatientId(patientId);
        fill(h, f);
        boolean dup = entries(patientId, h.getCategory()).stream().anyMatch(x -> x.getItemName().equals(h.getItemName())
                && Objects.equals(x.getRelation(), h.getRelation()));
        if (dup) throw new BizException("patient.historyDuplicate", h.getItemName());
        history.insert(h);
        // 记录了该类病史，原先的"否认"自动取消
        setDenied(patientId, h.getCategory(), false, false);
        log(patientId, "historyAdd", h.getCategory());
        return h;
    }

    @Transactional
    public PatientHistory update(Long patientId, Long id, HistoryForm f) {
        patient(patientId, true);
        PatientHistory h = entry(patientId, id);
        if (!h.getCategory().equals(f.category())) throw new BizException("error.validation", "category");
        fill(h, f);
        history.updateById(h);
        log(patientId, "historyUpdate", h.getCategory());
        return h;
    }

    /** 作废（逻辑删除，保留记录）。 */
    @Transactional
    public void remove(Long patientId, Long id) {
        patient(patientId, true);
        PatientHistory h = entry(patientId, id);
        history.deleteById(id);
        log(patientId, "historyVoid", h.getCategory());
    }

    private PatientHistory entry(Long patientId, Long id) {
        PatientHistory h = history.selectById(id);
        if (h == null || !h.getPatientId().equals(patientId)) throw BizException.notFound("history");
        return h;
    }

    private void fill(PatientHistory h, HistoryForm f) {
        if ((f.category() == null || !CATEGORIES.contains(f.category()))) throw new BizException("error.validation", "category");
        if (f.itemName() == null || f.itemName().isBlank() || f.itemName().trim().length() > 100)
            throw new BizException("error.validation", "itemName");
        String code = blank(f.itemCode());
        if (code != null && (code.length() > 32 || !CODED.contains(f.category()))) throw new BizException("error.validation", "itemCode");
        String relation = blank(f.relation());
        if ("FAMILY".equals(f.category()) ? relation == null || !RELATIONS.contains(relation) : relation != null)
            throw new BizException("error.validation", "relation");
        String detail = blank(f.detail());
        if (detail != null && detail.length() > 500) throw new BizException("error.validation", "detail");
        h.setCategory(f.category());
        h.setItemCode(code);
        h.setItemName(f.itemName().trim());
        h.setRelation(relation);
        h.setOccurTime(occurTime(f.occurTime()));
        h.setChronic("DISEASE".equals(f.category()) && Boolean.TRUE.equals(f.chronic()) ? 1 : 0);
        h.setDetail(detail);
    }

    /** 发生时间可只填年或年月（患者常只记得大概时间），不能晚于今天。 */
    static String occurTime(String v) {
        String s = blank(v);
        if (s == null) return null;
        try {
            LocalDate start;
            if (s.matches("\\d{4}")) start = LocalDate.of(Integer.parseInt(s), 1, 1);
            else if (s.matches("\\d{4}-\\d{2}")) start = YearMonth.parse(s).atDay(1);
            else if (s.matches("\\d{4}-\\d{2}-\\d{2}")) start = LocalDate.parse(s);
            else throw new BizException("patient.badOccurTime");
            if (start.getYear() < 1900 || start.isAfter(LocalDate.now())) throw new BizException("patient.badOccurTime");
        } catch (DateTimeParseException e) {
            throw new BizException("patient.badOccurTime");
        }
        return s;
    }

    // ------------------------------------------------------------------ 否认

    /** 标记某类病史"经询问否认"。已有该类记录时不能否认。 */
    @Transactional
    public HealthVO deny(Long patientId, DeniedForm f) {
        patient(patientId, true);
        if ((f.category() == null || !CATEGORIES.contains(f.category())) || f.denied() == null) throw new BizException("error.validation", "category");
        if (f.denied() && !entries(patientId, f.category()).isEmpty()) throw new BizException("patient.historyExists");
        setDenied(patientId, f.category(), f.denied(), true);
        return get(patientId);
    }

    private void setDenied(Long patientId, String category, boolean denied, boolean createIfMissing) {
        HealthProfile pr = createIfMissing ? profileForWrite(patientId) : profile(patientId);
        if (pr == null) return;
        Set<String> set = new LinkedHashSet<>(denied(pr));
        boolean changed = denied ? set.add(category) : set.remove(category);
        if (!changed) return;
        pr.setDenied(set.isEmpty() ? null : CATEGORIES.stream().filter(set::contains).reduce((a, b) -> a + "," + b).orElse(null));
        profiles.updateById(pr);
        if (createIfMissing) log(patientId, denied ? "historyDeny" : "historyUndeny", category);
    }

    // ------------------------------------------------------------------ 个人史、婚育史、月经史

    @Transactional
    public HealthVO saveProfile(Long patientId, ProfileForm f) {
        Patient p = patient(patientId, true);
        HealthProfile pr = profileForWrite(patientId);
        pr.setSmoking(oneOf(f.smoking(), "smoking", "NEVER", "CURRENT", "FORMER"));
        pr.setSmokingDetail(len(f.smokingDetail(), 100, "smokingDetail"));
        pr.setDrinking(oneOf(f.drinking(), "drinking", "NEVER", "OCCASIONAL", "REGULAR", "FORMER"));
        pr.setDrinkingDetail(len(f.drinkingDetail(), 100, "drinkingDetail"));
        pr.setPersonalNote(len(f.personalNote(), 500, "personalNote"));
        pr.setObstetricNote(len(f.obstetricNote(), 200, "obstetricNote"));
        // 孕产次、月经史只适用于女性（GB/T 2261.1 性别代码 2）；男性档案不保存这些项
        boolean female = !"1".equals(p.getGenderCode());
        Integer g = female ? range(f.pregnancies(), 0, 30, "pregnancies") : null;
        Integer births = female ? range(f.births(), 0, 30, "births") : null;
        if (g != null && births != null && births > g) throw new BizException("patient.birthsExceedPregnancies");
        pr.setPregnancies(g);
        pr.setBirths(births);
        pr.setMenarcheAge(female ? range(f.menarcheAge(), 8, 20, "menarcheAge") : null);
        pr.setCycleDays(female ? days(f.cycleDays(), "cycleDays") : null);
        pr.setPeriodDays(female ? days(f.periodDays(), "periodDays") : null);
        boolean menopause = female && Boolean.TRUE.equals(f.menopause());
        pr.setMenopause(menopause ? 1 : 0);
        pr.setMenopauseAge(menopause ? range(f.menopauseAge(), 30, 65, "menopauseAge") : null);
        if (female && !menopause && f.lmp() != null && f.lmp().isAfter(LocalDate.now())) throw new BizException("error.validation", "lmp");
        pr.setLmp(female && !menopause ? f.lmp() : null);
        pr.setMenstrualNote(female ? len(f.menstrualNote(), 200, "menstrualNote") : null);
        profiles.updateById(pr);
        log(patientId, "profileUpdate", null);
        return get(patientId);
    }

    private static String blank(String v) { return v == null || v.isBlank() ? null : v.trim(); }

    private static String oneOf(String v, String field, String... allowed) {
        String s = blank(v);
        if (s != null && !Arrays.asList(allowed).contains(s)) throw new BizException("error.validation", field);
        return s;
    }

    private static String len(String v, int max, String field) {
        String s = blank(v);
        if (s != null && s.length() > max) throw new BizException("error.validation", field);
        return s;
    }

    private static Integer range(Integer v, int min, int max, String field) {
        if (v != null && (v < min || v > max)) throw new BizException("error.validation", field);
        return v;
    }

    /** 天数：单个数字或范围，如 28 或 28-30。 */
    private static String days(String v, String field) {
        String s = blank(v);
        if (s != null && !s.matches("\\d{1,2}(-\\d{1,2})?")) throw new BizException("error.validation", field);
        return s;
    }

    private void log(Long patientId, String field, String category) {
        PatientChangeLog l = new PatientChangeLog();
        l.setOrgId(CurrentUser.orgIdOr(1L));
        l.setPatientId(patientId);
        l.setChangeType("UPDATE");
        l.setFieldName(field);
        l.setNewValue(category);   // 只记类别，不记病名
        l.setCreatedBy(CurrentUser.idOrNull());
        l.setCreatedAt(java.time.LocalDateTime.now());
        changes.insert(l);
    }

    // ------------------------------------------------------------------ 合并

    /** 档案合并：病史条目全部并入保留档案；个人史保留档案没有时整体迁入。 */
    @Override
    public void onMerge(Long keepPatientId, Long mergedPatientId) {
        for (PatientHistory h : entries(mergedPatientId, null)) {
            h.setPatientId(keepPatientId);
            history.updateById(h);
            setDenied(keepPatientId, h.getCategory(), false, false);   // 并入了该类记录，保留档案的"否认"不再成立
        }
        HealthProfile from = profile(mergedPatientId);
        if (from != null && profile(keepPatientId) == null) {
            from.setPatientId(keepPatientId);
            profiles.updateById(from);
        }
    }
}
