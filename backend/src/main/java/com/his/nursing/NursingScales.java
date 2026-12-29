package com.his.nursing;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 护理评估量表定义（条目、分值、风险分级）。量表本身是通用标准，不做维护；复评间隔、是否必须填写措施在 nur_assess_rule。
 * <ul>
 *   <li>BARTHEL 自理能力（Barthel 指数，WS/T 431 护理分级引用）：0–100 分，100 无需依赖、61–99 轻度、41–60 中度、≤40 重度依赖。</li>
 *   <li>BRADEN 压力性损伤风险（Braden 量表）：6–23 分，分数越低风险越高；≤9 极高危、10–12 高危、13–14 中危、15–18 低危、≥19 无风险。</li>
 *   <li>MORSE 跌倒风险（Morse 跌倒评估量表）：0–125 分，≥45 高危、25–44 中危、&lt;25 低危。</li>
 *   <li>PAIN 疼痛（数字评分法 NRS / 面部表情评分法）：0–10 分，0 无痛、1–3 轻度、4–6 中度、7–10 重度。</li>
 *   <li>ADMISSION 入院护理评估单：结构化表单，不计分。</li>
 * </ul>
 */
public final class NursingScales {
    private NursingScales() {}

    public static final String ADMISSION = "ADMISSION", BARTHEL = "BARTHEL", BRADEN = "BRADEN", MORSE = "MORSE", PAIN = "PAIN";
    /** 需要定期评估的风险量表（入院评估单之外）。 */
    public static final List<String> RISK_SCALES = List.of(BARTHEL, BRADEN, MORSE, PAIN);
    public static final List<String> ALL = List.of(ADMISSION, BARTHEL, BRADEN, MORSE, PAIN);

    public record Option(int score, String name, String nameEn) {}

    /** 条目：有 options 为单选；没有 options 为数值（min..max）。 */
    public record Item(String code, String name, String nameEn, List<Option> options, Integer min, Integer max) {
        boolean accepts(int v) {
            return options == null ? v >= min && v <= max : options.stream().anyMatch(o -> o.score() == v);
        }
    }

    /** 风险等级：分数区间（含两端），risk 0 无 / 1 低 / 2 中 / 3 高 / 4 极高，供界面着色。 */
    public record Level(String code, String name, String nameEn, int min, int max, int risk) {}

    public record Scale(String code, String name, String nameEn, int minScore, int maxScore, List<Item> items, List<Level> levels,
                        String measureDict) {
        public Level level(int score) {
            return levels.stream().filter(l -> score >= l.min() && score <= l.max()).findFirst().orElse(null);
        }
    }

    private static Option o(int s, String n, String e) { return new Option(s, n, e); }
    private static Item c(String code, String n, String e, Option... os) { return new Item(code, n, e, List.of(os), null, null); }
    private static Level l(String code, String n, String e, int min, int max, int risk) { return new Level(code, n, e, min, max, risk); }

    private static final Map<String, Scale> SCALES = new LinkedHashMap<>();

    static {
        SCALES.put(ADMISSION, new Scale(ADMISSION, "入院护理评估", "Admission Nursing Assessment", 0, 0, List.of(), List.of(), null));

        SCALES.put(BARTHEL, new Scale(BARTHEL, "自理能力评估（Barthel 指数）", "Barthel Index (ADL)", 0, 100, List.of(
                c("FEEDING", "进食", "Feeding", o(10, "完全独立", "Independent"), o(5, "需部分帮助", "Needs some help"), o(0, "需极大帮助或完全依赖", "Dependent")),
                c("BATHING", "洗澡", "Bathing", o(5, "完全独立", "Independent"), o(0, "需帮助", "Dependent")),
                c("GROOMING", "修饰（洗脸、刷牙、梳头、刮脸）", "Grooming", o(5, "完全独立", "Independent"), o(0, "需帮助", "Needs help")),
                c("DRESSING", "穿衣", "Dressing", o(10, "完全独立", "Independent"), o(5, "需部分帮助", "Needs some help"), o(0, "需极大帮助或完全依赖", "Dependent")),
                c("BOWELS", "控制大便", "Bowels", o(10, "可控制", "Continent"), o(5, "偶尔失控", "Occasional accident"), o(0, "完全失控", "Incontinent")),
                c("BLADDER", "控制小便", "Bladder", o(10, "可控制", "Continent"), o(5, "偶尔失控", "Occasional accident"), o(0, "完全失控", "Incontinent")),
                c("TOILET", "如厕", "Toilet use", o(10, "完全独立", "Independent"), o(5, "需部分帮助", "Needs some help"), o(0, "需极大帮助或完全依赖", "Dependent")),
                c("TRANSFER", "床椅转移", "Bed–chair transfer", o(15, "完全独立", "Independent"), o(10, "需少量帮助", "Minor help"),
                        o(5, "需极大帮助", "Major help"), o(0, "完全依赖", "Unable")),
                c("MOBILITY", "平地行走 45 米", "Walking 45 m on level ground", o(15, "完全独立", "Independent"), o(10, "需少量帮助", "Walks with help"),
                        o(5, "需极大帮助（可独立使用轮椅）", "Wheelchair independent"), o(0, "完全依赖", "Immobile")),
                c("STAIRS", "上下楼梯", "Stairs", o(10, "完全独立", "Independent"), o(5, "需部分帮助", "Needs help"), o(0, "需极大帮助或完全依赖", "Unable"))),
                List.of(l("SEVERE", "重度依赖", "Total dependence", 0, 40, 3), l("MODERATE", "中度依赖", "Moderate dependence", 41, 60, 2),
                        l("MILD", "轻度依赖", "Mild dependence", 61, 99, 1), l("NONE", "无需依赖", "Independent", 100, 100, 0)),
                null));

        SCALES.put(BRADEN, new Scale(BRADEN, "压力性损伤风险评估（Braden 量表）", "Braden Scale (pressure injury risk)", 6, 23, List.of(
                c("SENSORY", "感知能力", "Sensory perception", o(1, "完全受限", "Completely limited"), o(2, "大部分受限", "Very limited"),
                        o(3, "轻度受限", "Slightly limited"), o(4, "无损害", "No impairment")),
                c("MOISTURE", "潮湿程度", "Moisture", o(1, "持续潮湿", "Constantly moist"), o(2, "经常潮湿", "Very moist"),
                        o(3, "偶尔潮湿", "Occasionally moist"), o(4, "很少潮湿", "Rarely moist")),
                c("ACTIVITY", "活动能力", "Activity", o(1, "卧床", "Bedfast"), o(2, "坐椅子", "Chairfast"), o(3, "偶尔步行", "Walks occasionally"),
                        o(4, "经常步行", "Walks frequently")),
                c("MOBILITY", "移动能力", "Mobility", o(1, "完全不能移动", "Completely immobile"), o(2, "严重受限", "Very limited"),
                        o(3, "轻度受限", "Slightly limited"), o(4, "不受限", "No limitation")),
                c("NUTRITION", "营养摄取能力", "Nutrition", o(1, "非常差", "Very poor"), o(2, "可能不足", "Probably inadequate"),
                        o(3, "充足", "Adequate"), o(4, "丰富", "Excellent")),
                c("FRICTION", "摩擦力和剪切力", "Friction and shear", o(1, "存在问题", "Problem"), o(2, "潜在问题", "Potential problem"),
                        o(3, "无明显问题", "No apparent problem"))),
                List.of(l("VERY_HIGH", "极高危", "Very high risk", 6, 9, 4), l("HIGH", "高危", "High risk", 10, 12, 3),
                        l("MID", "中危", "Moderate risk", 13, 14, 2), l("LOW", "低危", "Low risk", 15, 18, 1), l("NONE", "无风险", "No risk", 19, 23, 0)),
                "NUR_MEASURE_BRADEN"));

        SCALES.put(MORSE, new Scale(MORSE, "跌倒风险评估（Morse 量表）", "Morse Fall Scale", 0, 125, List.of(
                c("HISTORY", "近 3 个月跌倒史", "History of falling (3 months)", o(0, "无", "No"), o(25, "有", "Yes")),
                c("SECONDARY", "超过一个医学诊断", "Secondary diagnosis", o(0, "无", "No"), o(15, "有", "Yes")),
                c("AID", "行走辅助", "Ambulatory aid", o(0, "不需要 / 卧床 / 护士协助", "None / bed rest / nurse assist"),
                        o(15, "拐杖、手杖、助行器", "Crutches / cane / walker"), o(30, "扶家具行走", "Furniture")),
                c("IV", "静脉输液或留置针", "IV therapy / heparin lock", o(0, "无", "No"), o(20, "有", "Yes")),
                c("GAIT", "步态", "Gait", o(0, "正常 / 卧床 / 轮椅代步", "Normal / bed rest / wheelchair"), o(10, "虚弱乏力", "Weak"),
                        o(20, "平衡失调 / 不平衡", "Impaired")),
                c("MENTAL", "认知状态", "Mental status", o(0, "了解自己的能力", "Oriented to own ability"),
                        o(15, "高估自己 / 忘记自己受限制", "Overestimates / forgets limitations"))),
                List.of(l("HIGH", "高危", "High risk", 45, 125, 3), l("MID", "中危", "Moderate risk", 25, 44, 2), l("LOW", "低危", "Low risk", 0, 24, 0)),
                "NUR_MEASURE_MORSE"));

        SCALES.put(PAIN, new Scale(PAIN, "疼痛评估", "Pain Assessment", 0, 10, List.of(
                new Item("SCORE", "疼痛评分", "Pain score", null, 0, 10)),
                List.of(l("SEVERE", "重度疼痛", "Severe pain", 7, 10, 3), l("MODERATE", "中度疼痛", "Moderate pain", 4, 6, 2),
                        l("MILD", "轻度疼痛", "Mild pain", 1, 3, 1), l("NONE", "无痛", "No pain", 0, 0, 0)),
                "NUR_MEASURE_PAIN"));
    }

    public static Scale get(String code) { return code == null ? null : SCALES.get(code); }

    public static List<Scale> all() { return List.copyOf(SCALES.values()); }
}
