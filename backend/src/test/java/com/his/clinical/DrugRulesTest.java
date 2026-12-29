package com.his.clinical;

import com.his.clinical.DrugRules.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DrugRulesTest {
    static BigDecimal n(String v) { return v == null ? null : new BigDecimal(v); }

    static DrugInfo drug(String code, String name, String ingredient, String cls, String abx, String maxS, String maxD) {
        return new DrugInfo(code, name, "WESTERN", ingredient, cls, false, abx, n(maxS), n(maxD), null, null, "g");
    }

    static final DrugInfo AMOX = new DrugInfo("A1", "阿莫西林胶囊", "WESTERN", "阿莫西林", "青霉素类", true, "UNRESTRICTED",
            n("1"), n("4"), null, null, "g");
    static final DrugInfo IBU = new DrugInfo("I1", "布洛芬混悬液", "WESTERN", "布洛芬", "非甾体抗炎药", false, "NONE",
            n("400"), n("1200"), n("10"), n("40"), "mg");
    static final DrugInfo CELE = drug("C1", "塞来昔布胶囊", "塞来昔布", "非甾体抗炎药", "NONE", "0.4", "0.4");
    static final DrugInfo LEVO = drug("L1", "左氧氟沙星片", "左氧氟沙星", "喹诺酮类", "RESTRICTED", "0.75", "0.75");
    static final DrugInfo MERO = drug("M1", "注射用美罗培南", "美罗培南", "碳青霉烯类", "SPECIAL", "2", "6");

    static Context ctx(String allergyStatus, List<Allergen> allergies, Double age, String weight, String abx, List<DrugInfo> others,
                       List<Interaction> rules) {
        return new Context(age, n(weight), 14, allergyStatus, allergies, "WESTERN", "NORMAL", null, 7, 3, abx, others, rules);
    }

    static Context adult() { return ctx("NONE", List.of(), 40.0, null, "RESTRICTED", List.of(), List.of()); }

    static Line line(DrugInfo d, String dose, Integer times, Integer days) { return new Line(d, n(dose), times, 1, days); }

    static List<String> types(List<Alert> as) { return as.stream().map(Alert::type).toList(); }

    @Test
    void cleanPrescriptionHasNoAlerts() {
        assertTrue(DrugRules.check(adult(), List.of(line(CELE, "0.2", 1, 5))).isEmpty());
    }

    @Test
    void allergyByClassBlocks() {
        var c = ctx("HAS", List.of(new Allergen(null, "青霉素")), 40.0, null, "RESTRICTED", List.of(), List.of());
        var as = DrugRules.check(c, List.of(line(AMOX, "0.5", 3, 3)));
        Alert a = as.stream().filter(x -> x.type().equals("ALLERGY")).findFirst().orElseThrow();
        assertEquals(Level.BLOCK, a.level());
        assertEquals("青霉素", a.args().get("allergen"));
        assertTrue(types(as).contains("SKIN_TEST"));
        // 按药品编码记录的过敏
        var c2 = ctx("HAS", List.of(new Allergen("A1", "某药")), 40.0, null, "RESTRICTED", List.of(), List.of());
        assertTrue(types(DrugRules.check(c2, List.of(line(AMOX, "0.5", 3, 3)))).contains("ALLERGY"));
        // 无关过敏原不提示；单字过敏原不匹配
        var c3 = ctx("HAS", List.of(new Allergen(null, "花粉"), new Allergen(null, "酒")), 40.0, null, "RESTRICTED", List.of(), List.of());
        assertFalse(types(DrugRules.check(c3, List.of(line(AMOX, "0.5", 3, 3)))).contains("ALLERGY"));
    }

    @Test
    void unknownAllergyWarnsOnce() {
        var c = ctx("UNKNOWN", List.of(), 40.0, null, "RESTRICTED", List.of(), List.of());
        var as = DrugRules.check(c, List.of(line(CELE, "0.2", 1, 3), line(LEVO, "0.5", 1, 3)));
        assertEquals(1, types(as).stream().filter("ALLERGY_UNKNOWN"::equals).count());
    }

    @Test
    void doseLimits() {
        var as = DrugRules.check(adult(), List.of(line(CELE, "0.6", 2, 3)));
        assertTrue(types(as).containsAll(List.of("DOSE_SINGLE", "DOSE_DAILY")));
        Alert d = as.stream().filter(x -> x.type().equals("DOSE_DAILY")).findFirst().orElseThrow();
        assertEquals("1.2", d.args().get("dose"));
        // 每日一次 0.4g：不超
        assertTrue(DrugRules.check(adult(), List.of(line(CELE, "0.4", 1, 3))).isEmpty());
        // PRN（无频次）只校验单次
        assertTrue(DrugRules.check(adult(), List.of(new Line(CELE, n("0.4"), null, null, 3))).isEmpty());
    }

    @Test
    void pediatricDoseByWeight() {
        // 20kg 儿童：单次上限 200mg，每日 800mg
        var c = ctx("NONE", List.of(), 6.0, "20", "NONE", List.of(), List.of());
        var as = DrugRules.check(c, List.of(line(IBU, "250", 4, 3)));
        assertTrue(types(as).containsAll(List.of("PED_DOSE_SINGLE", "PED_DOSE_DAILY")));
        assertTrue(DrugRules.check(c, List.of(line(IBU, "200", 3, 3))).isEmpty());
        // 没有体重：提醒填写
        var noWeight = ctx("NONE", List.of(), 6.0, null, "NONE", List.of(), List.of());
        assertTrue(types(DrugRules.check(noWeight, List.of(line(IBU, "200", 3, 3)))).contains("PED_WEIGHT"));
        // 成人不按体重
        var grown = ctx("NONE", List.of(), 30.0, null, "NONE", List.of(), List.of());
        assertTrue(DrugRules.check(grown, List.of(line(IBU, "200", 3, 3))).isEmpty());
    }

    @Test
    void duplicateIngredientAndClass() {
        DrugInfo ibuTab = drug("I2", "布洛芬片", "布洛芬", "非甾体抗炎药", "NONE", "0.6", "2.4");
        var as = DrugRules.check(adult(), List.of(line(IBU, "200", 3, 3), line(ibuTab, "0.2", 3, 3)));
        assertTrue(types(as).contains("DUPLICATE"));
        var as2 = DrugRules.check(adult(), List.of(line(ibuTab, "0.2", 3, 3), line(CELE, "0.2", 1, 3)));
        assertTrue(types(as2).contains("DUP_CLASS"));
        assertFalse(types(as2).contains("DUPLICATE"));
        // 与其他有效处方重复
        var c = ctx("NONE", List.of(), 40.0, null, "NONE", List.of(CELE), List.of());
        assertTrue(types(DrugRules.check(c, List.of(line(ibuTab, "0.2", 3, 3)))).contains("DUP_CLASS"));
    }

    @Test
    void interactionsGraded() {
        var forbid = new Interaction("INGREDIENT", "甘草", "INGREDIENT", "海藻", "FORBID", "十八反：甘草反海藻", null);
        var caution = new Interaction("INGREDIENT", "克拉霉素", "CLASS", "他汀类", "CAUTION", "肌病风险", null);
        DrugInfo gancao = new DrugInfo("H1", "甘草", "HERB_PIECE", "甘草", null, false, "NONE", n("10"), null, null, null, "g");
        DrugInfo haizao = new DrugInfo("H2", "海藻", "HERB_PIECE", "海藻", null, false, "NONE", n("12"), null, null, null, "g");
        var herbCtx = new Context(40.0, null, 14, "NONE", List.of(), "HERBAL", "NORMAL", 7, 7, 3, "NONE", List.of(), List.of(forbid));
        var as = DrugRules.check(herbCtx, List.of(line(haizao, "10", null, null), line(gancao, "6", null, null)));
        Alert a = as.stream().filter(x -> x.type().equals("INTERACTION")).findFirst().orElseThrow();
        assertEquals(Level.BLOCK, a.level());
        assertEquals("INTERACTION:H1:H2", a.key(), "key 与开药顺序无关");

        DrugInfo clari = drug("K1", "克拉霉素片", "克拉霉素", "大环内酯类", "UNRESTRICTED", "0.5", "1");
        DrugInfo atorva = drug("T1", "阿托伐他汀钙片", "阿托伐他汀", "他汀类", "NONE", "0.08", "0.08");
        var c = ctx("NONE", List.of(), 40.0, null, "RESTRICTED", List.of(atorva), List.of(caution));
        Alert w = DrugRules.check(c, List.of(line(clari, "0.25", 2, 5))).stream()
                .filter(x -> x.type().equals("INTERACTION")).findFirst().orElseThrow();
        assertEquals(Level.WARN, w.level());
    }

    @Test
    void herbalDoseAndDoses() {
        DrugInfo xixin = new DrugInfo("H3", "细辛", "HERB_PIECE", "细辛", null, false, "NONE", n("3"), null, null, null, "g");
        var c = new Context(40.0, null, 14, "NONE", List.of(), "HERBAL", "NORMAL", 14, 7, 3, "NONE", List.of(), List.of());
        var as = DrugRules.check(c, List.of(line(xixin, "6", null, null)));
        assertTrue(types(as).containsAll(List.of("HERB_DOSE", "DAYS")));
    }

    @Test
    void daysLimitByPrescriptionType() {
        assertTrue(types(DrugRules.check(adult(), List.of(line(CELE, "0.2", 1, 10)))).contains("DAYS"));
        var emergency = new Context(40.0, null, 14, "NONE", List.of(), "WESTERN", "EMERGENCY", null, 7, 3, "NONE", List.of(), List.of());
        assertTrue(types(DrugRules.check(emergency, List.of(line(CELE, "0.2", 1, 4)))).contains("DAYS"));
        assertFalse(types(DrugRules.check(emergency, List.of(line(CELE, "0.2", 1, 3)))).contains("DAYS"));
    }

    @Test
    void antibacterialPrivilege() {
        // 主治（限制级）可开限制级，不能开特殊级
        assertFalse(types(DrugRules.check(adult(), List.of(line(LEVO, "0.5", 1, 3)))).contains("ABX"));
        Alert a = DrugRules.check(adult(), List.of(line(MERO, "1", 3, 3))).stream()
                .filter(x -> x.type().equals("ABX")).findFirst().orElseThrow();
        assertEquals(Level.DENY, a.level());
        // 没有处方权的医生
        var none = ctx("NONE", List.of(), 40.0, null, null, List.of(), List.of());
        assertTrue(types(DrugRules.check(none, List.of(line(AMOX, "0.5", 3, 3)))).contains("ABX"));
    }

    @Test
    void unresolvedNeedsReasonOrConfirmation() {
        List<Alert> as = List.of(
                new Alert("ALLERGY:A1", "ALLERGY", Level.BLOCK, "A1", "x", Map.of()),
                new Alert("DAYS:A1", "DAYS", Level.WARN, "A1", "x", Map.of()));
        assertEquals(2, DrugRules.unresolved(as, Map.of(), false).size());
        assertEquals(1, DrugRules.unresolved(as, Map.of(), true).size());
        assertEquals(1, DrugRules.unresolved(as, Map.of("ALLERGY:A1", "  "), true).size());
        assertTrue(DrugRules.unresolved(as, Map.of("ALLERGY:A1", "已皮试阴性，患者知情同意"), true).isEmpty());
        var deny = List.of(new Alert("ABX:M1", "ABX", Level.DENY, "M1", "x", Map.of()));
        assertEquals(1, DrugRules.unresolved(deny, Map.of("ABX:M1", "急需"), true).size());
    }
}
