package com.his.clinical;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * 基础用药规则（RUL-01~04）与抗菌药物分级。纯计算，不访问数据库，便于单元测试。
 * <p>
 * 提示分三级：
 * <ul>
 *   <li>DENY 不能开：抗菌药物超出本人处方权；</li>
 *   <li>BLOCK 拦截：药物过敏、配伍"禁用"，医生填写理由后才能签发（理由留痕）；</li>
 *   <li>WARN 提醒：剂量超限、重复用药、配伍"慎用"、天数超限、需皮试、过敏史未知等，医生确认后签发。</li>
 * </ul>
 * 每条提示有稳定的 key（类型 + 药品编码），医生的理由按 key 对应，重新校验时仍能匹配。
 */
public final class DrugRules {
    private DrugRules() {}

    public enum Level { DENY, BLOCK, WARN }

    public static final String HERBAL = "HERBAL", EMERGENCY = "EMERGENCY";
    private static final List<String> ABX_ORDER = List.of("NONE", "UNRESTRICTED", "RESTRICTED", "SPECIAL");

    /** 药品的规则属性。剂量类数值的单位为 doseUnit（中药为克/剂）。 */
    public record DrugInfo(String code, String name, String category, String ingredient, String drugClass, boolean skinTest,
                           String abxLevel, BigDecimal maxSingle, BigDecimal maxDaily, BigDecimal pedSinglePerKg,
                           BigDecimal pedDailyPerKg, String doseUnit) {}

    /** 处方的一行：单次剂量、频次（每 freqDays 天 freqTimes 次，PRN 等为空）、天数。 */
    public record Line(DrugInfo drug, BigDecimal dose, Integer freqTimes, Integer freqDays, Integer days) {}

    public record Allergen(String code, String name) {}

    /** 配伍规则：kind 为 INGREDIENT（成分）或 CLASS（药理分类）。severity：FORBID 禁用 / CAUTION 慎用。 */
    public record Interaction(String aKind, String aValue, String bKind, String bValue, String severity, String description,
                              String descriptionEn) {}

    /**
     * @param ageYears     患者年龄（周岁，可带小数），未知为 null
     * @param otherActive  同一患者其他有效处方中的药品（本次就诊其他处方、仍在用药期内的处方）
     */
    public record Context(Double ageYears, BigDecimal weightKg, int pediatricAge, String allergyStatus, List<Allergen> allergies,
                          String rxKind, String rxType, Integer herbDoses, int normalMaxDays, int emergencyMaxDays,
                          String doctorAbxLevel, List<DrugInfo> otherActive, List<Interaction> interactions) {}

    public record Alert(String key, String type, Level level, String drugCode, String drugName, Map<String, Object> args) {}

    public static List<Alert> check(Context c, List<Line> lines) {
        Map<String, Alert> out = new LinkedHashMap<>();
        boolean herbal = HERBAL.equals(c.rxKind());
        boolean child = c.ageYears() != null && c.ageYears() < c.pediatricAge();
        int maxDays = EMERGENCY.equals(c.rxType()) ? c.emergencyMaxDays() : c.normalMaxDays();

        // RUL-01：过敏史未知
        if (c.allergyStatus() == null || "UNKNOWN".equals(c.allergyStatus()))
            add(out, new Alert("ALLERGY_UNKNOWN", "ALLERGY_UNKNOWN", Level.WARN, null, null, Map.of()));
        // 儿童没有体重，无法按体重校验
        if (child && c.weightKg() == null && lines.stream().anyMatch(l -> l.drug().pedSinglePerKg() != null || l.drug().pedDailyPerKg() != null))
            add(out, new Alert("PED_WEIGHT", "PED_WEIGHT", Level.WARN, null, null, Map.of()));
        if (herbal && c.herbDoses() != null && c.herbDoses() > maxDays)
            add(out, new Alert("DAYS", "DAYS", Level.WARN, null, null, Map.of("days", c.herbDoses(), "max", maxDays)));

        for (Line l : lines) {
            DrugInfo d = l.drug();
            // 抗菌药物分级
            if (rank(d.abxLevel()) > 0 && rank(d.abxLevel()) > rank(c.doctorAbxLevel()))
                add(out, alert("ABX", Level.DENY, d, null, Map.of("level", d.abxLevel(), "mine", nz(c.doctorAbxLevel(), "NONE"))));
            // RUL-01：过敏
            for (Allergen a : c.allergies()) {
                if (allergic(a, d)) { add(out, alert("ALLERGY", Level.BLOCK, d, null, Map.of("allergen", a.name()))); break; }
            }
            if (d.skinTest()) add(out, alert("SKIN_TEST", Level.WARN, d, null, Map.of()));
            // RUL-02：剂量
            BigDecimal dose = l.dose();
            if (dose != null && dose.signum() > 0) {
                String unit = nz(d.doseUnit(), "");
                if (herbal) {
                    if (gt(dose, d.maxSingle())) add(out, alert("HERB_DOSE", Level.WARN, d, null, Map.of("dose", plain(dose), "max", plain(d.maxSingle()), "unit", unit)));
                } else {
                    if (gt(dose, d.maxSingle())) add(out, alert("DOSE_SINGLE", Level.WARN, d, null, Map.of("dose", plain(dose), "max", plain(d.maxSingle()), "unit", unit)));
                    BigDecimal daily = daily(l);
                    if (daily != null && gt(daily, d.maxDaily())) add(out, alert("DOSE_DAILY", Level.WARN, d, null, Map.of("dose", plain(daily), "max", plain(d.maxDaily()), "unit", unit)));
                    if (child && c.weightKg() != null) {
                        BigDecimal maxS = perKg(d.pedSinglePerKg(), c.weightKg());
                        if (gt(dose, maxS)) add(out, alert("PED_DOSE_SINGLE", Level.WARN, d, null, Map.of("dose", plain(dose), "max", plain(maxS), "unit", unit, "weight", plain(c.weightKg()))));
                        BigDecimal maxD = perKg(d.pedDailyPerKg(), c.weightKg());
                        if (daily != null && gt(daily, maxD)) add(out, alert("PED_DOSE_DAILY", Level.WARN, d, null, Map.of("dose", plain(daily), "max", plain(maxD), "unit", unit, "weight", plain(c.weightKg()))));
                    }
                }
            }
            // 处方天数
            if (!herbal && l.days() != null && l.days() > maxDays)
                add(out, alert("DAYS", Level.WARN, d, null, Map.of("days", l.days(), "max", maxDays)));
        }

        // RUL-03：重复用药（本处方内、与其他有效处方）
        for (int i = 0; i < lines.size(); i++) {
            DrugInfo a = lines.get(i).drug();
            for (int j = i + 1; j < lines.size(); j++) duplicate(out, a, lines.get(j).drug(), herbal);
            for (DrugInfo o : c.otherActive()) duplicate(out, a, o, herbal);
        }

        // RUL-04：配伍禁忌
        for (int i = 0; i < lines.size(); i++) {
            DrugInfo a = lines.get(i).drug();
            List<DrugInfo> others = new ArrayList<>();
            for (int j = i + 1; j < lines.size(); j++) others.add(lines.get(j).drug());
            others.addAll(c.otherActive());
            for (DrugInfo b : others) {
                for (Interaction r : c.interactions()) {
                    if ((matches(r.aKind(), r.aValue(), a) && matches(r.bKind(), r.bValue(), b))
                            || (matches(r.aKind(), r.aValue(), b) && matches(r.bKind(), r.bValue(), a))) {
                        Level lv = "FORBID".equals(r.severity()) ? Level.BLOCK : Level.WARN;
                        Map<String, Object> args = new LinkedHashMap<>();
                        args.put("other", b.name());
                        args.put("description", r.description());
                        args.put("descriptionEn", nz(r.descriptionEn(), r.description()));
                        add(out, alert("INTERACTION", lv, a, b, args));
                        break;
                    }
                }
            }
        }
        return new ArrayList<>(out.values());
    }

    /** 仍未处理的提示：DENY 一律不能签发；BLOCK 要有理由；WARN 要医生确认。 */
    public static List<Alert> unresolved(List<Alert> alerts, Map<String, String> reasons, boolean confirmed) {
        return alerts.stream().filter(a -> switch (a.level()) {
            case DENY -> true;
            case BLOCK -> reasons == null || reasons.get(a.key()) == null || reasons.get(a.key()).isBlank();
            case WARN -> !confirmed;
        }).toList();
    }

    public static int rank(String abxLevel) {
        int i = ABX_ORDER.indexOf(abxLevel == null ? "NONE" : abxLevel);
        return Math.max(i, 0);
    }

    // ------------------------------------------------------------------ 内部

    private static void duplicate(Map<String, Alert> out, DrugInfo a, DrugInfo b, boolean herbal) {
        boolean sameIngredient = a.ingredient() != null ? a.ingredient().equals(b.ingredient()) : a.code().equals(b.code());
        if (sameIngredient) {
            add(out, alert("DUPLICATE", Level.WARN, a, b, Map.of("other", b.name())));
        } else if (!herbal && a.drugClass() != null && a.drugClass().equals(b.drugClass())) {
            add(out, alert("DUP_CLASS", Level.WARN, a, b, Map.of("other", b.name(), "drugClass", a.drugClass())));
        }
    }

    static boolean allergic(Allergen a, DrugInfo d) {
        if (a.code() != null && a.code().equals(d.code())) return true;
        String n = a.name() == null ? "" : a.name().replaceAll("\\s+", "").replace("过敏", "");
        if (n.endsWith("类")) n = n.substring(0, n.length() - 1);
        if (n.length() < 2) return false;
        return contains(d.name(), n) || contains(d.ingredient(), n) || contains(d.drugClass(), n)
                || (d.ingredient() != null && d.ingredient().length() >= 2 && n.contains(d.ingredient()));
    }

    private static boolean matches(String kind, String value, DrugInfo d) {
        if ("CLASS".equals(kind)) return value.equals(d.drugClass());
        return d.ingredient() != null ? value.equals(d.ingredient()) : contains(d.name(), value);
    }

    private static BigDecimal daily(Line l) {
        if (l.freqTimes() == null || l.freqTimes() <= 0) return null;
        int days = l.freqDays() == null || l.freqDays() <= 0 ? 1 : l.freqDays();
        return l.dose().multiply(BigDecimal.valueOf(l.freqTimes())).divide(BigDecimal.valueOf(days), 4, RoundingMode.HALF_UP);
    }

    private static BigDecimal perKg(BigDecimal perKg, BigDecimal weight) {
        return perKg == null ? null : perKg.multiply(weight).setScale(4, RoundingMode.HALF_UP);
    }

    private static boolean gt(BigDecimal v, BigDecimal max) { return max != null && max.signum() > 0 && v.compareTo(max) > 0; }

    private static String plain(BigDecimal v) { return v == null ? "" : v.stripTrailingZeros().toPlainString(); }

    private static boolean contains(String s, String part) { return s != null && s.contains(part); }

    private static String nz(String s, String dft) { return s == null ? dft : s; }

    private static Alert alert(String type, Level level, DrugInfo d, DrugInfo other, Map<String, Object> args) {
        String key = type + ":" + d.code();
        if (other != null) {
            String a = d.code(), b = other.code();
            key = type + ":" + (a.compareTo(b) <= 0 ? a + ":" + b : b + ":" + a);
        }
        return new Alert(key, type, level, d.code(), d.name(), args);
    }

    private static void add(Map<String, Alert> out, Alert a) { out.putIfAbsent(a.key(), a); }
}
