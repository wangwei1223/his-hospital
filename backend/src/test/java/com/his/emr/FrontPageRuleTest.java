package com.his.emr;

import com.his.catalog.Icd;
import com.his.emr.FrontPageService.*;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** 病案首页的必填与逻辑校验、诊断文本拆分、费用与天数等纯计算（不连数据库）。 */
class FrontPageRuleTest {

    static Icd icd(String system, String code, String gender, String opType) {
        Icd i = new Icd();
        i.setCodeSystem(system);
        i.setCode(code);
        i.setName(code);
        i.setGenderLimit(gender);
        i.setOpType(opType);
        i.setStatus(1);
        return i;
    }

    static Map<String, Icd> lib(Icd... xs) {
        Map<String, Icd> m = new HashMap<>();
        for (Icd x : xs) m.put(x.getCode(), x);
        return m;
    }

    /** 一份全部合格的首页数据 */
    static Map<String, String> data() {
        Map<String, String> d = new HashMap<>();
        for (String k : FrontPageService.REQUIRED) d.put(k, "1");
        for (String k : FrontPageService.RECOMMENDED) d.put(k, "x");
        d.put("nationality", "CHN");
        d.put("ethnicity", "01");
        d.put("gender", "1");
        d.put("birthDate", "1960-01-01");
        d.put("admitTime", "2026-12-01 08:00");
        d.put("dischargeTime", "2026-12-10 09:00");
        d.put("feeTotal", "100.00");
        d.put("F01", "60.00");
        d.put("F13", "40.00");
        return d;
    }

    static Map<String, String> secret() {
        return Map.of("currentAddress", "地址", "idNo", "1", "phone", "1", "contactPhone", "1");
    }

    static List<Diag> diags(Diag... extra) {
        List<Diag> l = new ArrayList<>(List.of(new Diag("OUTPATIENT", "J18.900", "肺炎", null), new Diag("MAIN", "J18.900", "肺炎", "1")));
        l.addAll(List.of(extra));
        return l;
    }

    static final Map<String, Icd> DL = lib(icd(Icd.DIAG, "J18.900", null, null), icd(Icd.DIAG, "S72.000", null, null),
            icd(Icd.DIAG, "W19.x00", null, null), icd(Icd.DIAG, "O80.000", "2", null), icd(Icd.DIAG, "C16.900", null, null),
            icd(Icd.DIAG, "M8140/3", null, null));
    static final Map<String, Icd> OL = lib(icd(Icd.OP, "47.0900", null, "SURGERY"), icd(Icd.OP, "74.1x00", "2", "SURGERY"));

    static Set<String> keys(List<Issue> is, String level) {
        Set<String> s = new TreeSet<>();
        for (Issue i : is) if (level.equals(i.level())) s.add(i.key() + ":" + i.field());
        return s;
    }

    static List<Issue> run(String stage, Map<String, String> d, List<Diag> ds, List<Op> os) {
        return FrontPageService.validate(stage, d, secret(), ds, os, DL, OL, false);
    }

    @Test
    void cleanSheetHasNoIssues() {
        assertThat(run("SUBMIT", data(), diags(), List.of())).isEmpty();
    }

    @Test
    void requiredFieldsAndConditionalRequired() {
        Map<String, String> d = data();
        d.remove("rh");
        d.remove("ethnicity");
        d.remove("chief");
        d.put("dischargeWay", "2");
        d.put("readmit31", "2");
        d.put("allergyFlag", "2");
        Set<String> err = keys(FrontPageService.validate("SUBMIT", d, Map.of(), diags(), List.of(), DL, OL, false), "ERROR");
        assertThat(err).contains("required:rh", "required:ethnicity", "required:receivingOrg", "required:readmitPurpose",
                "required:allergyDrugs", "required:currentAddress");
        Set<String> warn = keys(FrontPageService.validate("SUBMIT", d, Map.of(), diags(), List.of(), DL, OL, false), "WARN");
        assertThat(warn).contains("required:chief", "required:idNo", "required:phone");
    }

    @Test
    void deathNeedsAutopsyAndNoReadmission() {
        Map<String, String> d = data();
        d.put("dischargeWay", "5");
        d.put("readmit31", "2");
        d.put("readmitPurpose", "复查");
        assertThat(keys(run("SUBMIT", d, diags(), List.of()), "ERROR")).contains("required:autopsy", "deathReadmit:readmit31");
        Map<String, String> alive = data();
        alive.put("autopsy", "2");
        assertThat(keys(run("SUBMIT", alive, diags(), List.of()), "WARN")).contains("autopsyNotDeath:autopsy");
    }

    @Test
    void diagnosisLogic() {
        // 损伤须有外部原因；入院病情；重复；性别；主要诊断不能是外部原因码；病理须形态学码
        List<Diag> ds = new ArrayList<>(List.of(new Diag("OUTPATIENT", "J18.900", "肺炎", null),
                new Diag("MAIN", "W19.x00", "跌倒", "1"),
                new Diag("OTHER", "S72.000", "股骨颈骨折", null),
                new Diag("OTHER", "O80.000", "分娩", "4"),
                new Diag("OTHER", "O80.000", "分娩", "4"),
                new Diag("PATHOLOGY", "C16.900", "病理", null)));
        Set<String> err = keys(run("SUBMIT", data(), ds, List.of()), "ERROR");
        assertThat(err).contains("mainDiagExternal:diagnoses", "externalRequired:externalCause", "diagCondition:diagnoses",
                "diagDuplicate:diagnoses", "genderMismatch:diagnoses", "pathologyCodeInvalid:diagnoses");
        // 补上外部原因后不再要求
        ds.add(new Diag("EXTERNAL", "W19.x00", "跌倒", null));
        assertThat(keys(run("SUBMIT", data(), ds, List.of()), "ERROR")).doesNotContain("externalRequired:externalCause");
    }

    @Test
    void mainDiagnosisMissingOrMultiple() {
        List<Diag> none = List.of(new Diag("OUTPATIENT", "J18.900", "肺炎", null));
        assertThat(keys(run("SUBMIT", data(), none, List.of()), "ERROR")).contains("mainDiagMissing:diagnoses");
        assertThat(keys(run("SUBMIT", data(), diags(new Diag("MAIN", "S72.000", "骨折", "1")), List.of()), "ERROR"))
                .contains("mainDiagMultiple:diagnoses");
    }

    @Test
    void unknownCodeIsWarningAtSubmitAndErrorAtCoding() {
        List<Diag> ds = diags(new Diag("OTHER", "Z99.999", "库外", "4"));
        assertThat(keys(run("SUBMIT", data(), ds, List.of()), "WARN")).contains("codeNotFound:diagnoses");
        assertThat(keys(run("SUBMIT", data(), ds, List.of()), "ERROR")).doesNotContain("codeNotFound:diagnoses");
        assertThat(keys(run("CODE", data(), ds, List.of()), "ERROR")).contains("codeNotFound:diagnoses");
    }

    @Test
    void tumorSuggestsPathology() {
        List<Diag> ds = diags(new Diag("OTHER", "C16.900", "胃癌", "1"));
        assertThat(keys(run("SUBMIT", data(), ds, List.of()), "WARN")).contains("pathologyRecommended:pathology");
        List<Diag> withPath = diags(new Diag("OTHER", "C16.900", "胃癌", "1"), new Diag("PATHOLOGY", "M8140/3", "腺癌", null));
        Set<String> w = keys(run("SUBMIT", data(), withPath, List.of()), "WARN");
        assertThat(w).doesNotContain("pathologyRecommended:pathology").contains("required:pathologyNo");
    }

    @Test
    void operationLogic() {
        LocalDateTime before = LocalDateTime.of(2026, 11, 20, 9, 0);
        List<Op> os = List.of(
                new Op("74.1x00", "剖宫产", before, 3, null, null, null, null, null, "1", null),
                new Op("47.0900", "阑尾切除术", LocalDateTime.of(2026, 12, 2, 9, 0), null, "马俊", null, null, "1", "1", "23", null),
                new Op(null, null, null, null, null, null, null, null, null, null, null));
        Set<String> err = keys(run("SUBMIT", data(), diags(), os), "ERROR");
        assertThat(err).contains("opDateRange:operations", "opSurgeon:operations", "opAnesthetist:operations", "genderMismatch:operations",
                "opLevel:operations", "opCodeEmpty:operations", "opNameEmpty:operations", "opDateRequired:operations");
        // 局部麻醉（23）不要求麻醉医师：第 2 条只缺级别
        long op2 = run("SUBMIT", data(), diags(), List.of(os.get(1))).stream().filter(i -> "ERROR".equals(i.level())).count();
        assertThat(keys(run("SUBMIT", data(), diags(), List.of(os.get(1))), "ERROR")).containsExactly("opLevel:operations");
        assertThat(op2).isEqualTo(1);
    }

    @Test
    void newbornAndWeights() {
        Map<String, String> d = data();
        d.put("birthDate", "2026-11-25");
        Set<String> err = keys(run("SUBMIT", d, diags(), List.of()), "ERROR");
        assertThat(err).contains("newbornWeight:newbornAdmitWeight", "newbornWeight:newbornBirthWeight");
        d.put("newbornAdmitWeight", "3100");
        d.put("newbornBirthWeight", "50");
        assertThat(keys(run("SUBMIT", d, diags(), List.of()), "ERROR")).containsExactly("weightRange:newbornBirthWeight");
    }

    @Test
    void feeTotalMustMatchItems() {
        Map<String, String> d = data();
        d.put("feeTotal", "120.00");
        assertThat(keys(run("SUBMIT", d, diags(), List.of()), "ERROR")).containsExactly("feeMismatch:fees");
    }

    @Test
    void dischargeBeforeAdmission() {
        Map<String, String> d = data();
        d.put("dischargeTime", "2026-11-30 08:00");
        assertThat(keys(run("SUBMIT", d, diags(), List.of()), "ERROR")).contains("dischargeBeforeAdmit:dischargeTime");
    }

    @Test
    void splitDiagnosisText() {
        assertThat(FrontPageService.splitDiagnoses("1.肺炎，未特指 2.原发性高血压；3.一D自拟诊断"))
                .containsExactly("肺炎，未特指", "原发性高血压", "一D自拟诊断");
        assertThat(FrontPageService.splitDiagnoses("1、2型糖尿病\n2、高血压病 3级")).containsExactly("2型糖尿病", "高血压病 3级");
        assertThat(FrontPageService.splitDiagnoses("慢性阻塞性肺疾病急性加重")).containsExactly("慢性阻塞性肺疾病急性加重");
        assertThat(FrontPageService.splitDiagnoses("  ")).isEmpty();
    }

    @Test
    void genderRulesAndRanges() {
        assertThat(FrontPageService.diagGender("O80.000")).isEqualTo("2");
        assertThat(FrontPageService.diagGender("N40.x00")).isEqualTo("1");
        assertThat(FrontPageService.diagGender("N39.000")).isNull();
        assertThat(FrontPageService.diagGender("M8140/3")).isNull();
        assertThat(FrontPageService.opGender("74.1x00")).isEqualTo("2");
        assertThat(FrontPageService.opGender("60.2900")).isEqualTo("1");
        assertThat(FrontPageService.opGender("47.0900")).isNull();
        assertThat(FrontPageService.inRange("D48.900", "C00", "D48")).isTrue();
        assertThat(FrontPageService.inRange("D50.900", "C00", "D48")).isFalse();
        assertThat(FrontPageService.isExternal("W19.x00")).isTrue();
        assertThat(FrontPageService.isExternal("S72.000")).isFalse();
    }

    @Test
    void lengthOfStayAndPayMethod() {
        assertThat(FrontPageService.losDays(LocalDateTime.of(2026, 12, 1, 23, 0), LocalDateTime.of(2026, 12, 1, 23, 30))).isEqualTo(1);
        assertThat(FrontPageService.losDays(LocalDateTime.of(2026, 12, 1, 23, 0), LocalDateTime.of(2026, 12, 3, 1, 0))).isEqualTo(2);
        assertThat(FrontPageService.payMethod("310")).isEqualTo("1");
        assertThat(FrontPageService.payMethod("390")).isEqualTo("2");
        assertThat(FrontPageService.payMethod("SELF")).isEqualTo("7");
        assertThat(FrontPageService.payMethod(null)).isEqualTo("7");
        assertThat(FrontPageService.payMethod("OTHER")).isEqualTo("9");
    }

    @Test
    void masking() {
        Map<String, String> m = FrontPageService.mask(Map.of("idNo", "110101196001011234", "phone", "13800138000", "workAddress", "北京市朝阳区某路 1 号"));
        assertThat(m.get("idNo")).isEqualTo("110***********1234");
        assertThat(m.get("phone")).isEqualTo("138****8000");
        assertThat(m.get("workAddress")).isEqualTo("北京市朝阳区****");
    }

    @Test
    void cleanRowsDropsEmptyAndAssignsCondition() {
        List<Diag> c = FrontPageService.cleanDiagnoses(List.of(new Diag("PATHOLOGY", "M8140/3", "腺癌", "1"), new Diag("OTHER", " ", " ", null),
                new Diag("MAIN", "J18.900", "肺炎", "1")));
        assertThat(c).extracting(Diag::kind).containsExactly("MAIN", "PATHOLOGY");
        assertThat(c.get(1).admitCondition()).isNull();
    }
}
