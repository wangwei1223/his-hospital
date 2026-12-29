package com.his.sim.exam;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ExamResultGeneratorTest {
    private final ExamResultGenerator gen;

    ExamResultGeneratorTest() throws Exception { gen = new ExamResultGenerator(JsonMapper.builder().build()); }

    private static final List<ExamResultGenerator.Item> CBC = List.of(new ExamResultGenerator.Item("90000041", "血常规（五分类）"));

    @RepeatedTest(20)
    void normalHasNoFlags() {
        var r = gen.lab(CBC, ExamResultGenerator.NORMAL, false);
        assertEquals(16, r.size());
        assertTrue(r.stream().allMatch(x -> x.flag() == null));
    }

    @RepeatedTest(20)
    void abnormalHasFlagsButNoCritical() {
        var r = gen.lab(List.of(new ExamResultGenerator.Item("90000058", "血钾"), new ExamResultGenerator.Item("90000059", "血钠"),
                new ExamResultGenerator.Item("90000042", "尿常规")), ExamResultGenerator.ABNORMAL, true);
        assertTrue(r.stream().anyMatch(x -> x.flag() != null));
        assertTrue(r.stream().noneMatch(x -> "HH".equals(x.flag()) || "LL".equals(x.flag())));
    }

    @RepeatedTest(20)
    void criticalHasCriticalFlag() {
        var r = gen.lab(CBC, ExamResultGenerator.CRITICAL, false);
        assertTrue(r.stream().anyMatch(x -> "HH".equals(x.flag()) || "LL".equals(x.flag())));
        var bc = gen.lab(List.of(new ExamResultGenerator.Item("90000069", "血培养")), ExamResultGenerator.CRITICAL, false);
        assertEquals("AA", bc.getFirst().flag());
    }

    @Test
    void textReportsMatchTemplates() {
        var t = gen.text(List.of(new ExamResultGenerator.Item("90000086", "计算机体层成像（CT）平扫（颅脑）")), ExamResultGenerator.CRITICAL);
        assertEquals("AA", t.flag());
        assertTrue(t.impression().contains("危急值"));
        var n = gen.text(List.of(new ExamResultGenerator.Item("90000109", "纯音听阈测定")), ExamResultGenerator.NORMAL);
        assertNull(n.flag());
        assertTrue(n.impression().contains("听力正常"));
        var multi = gen.text(List.of(new ExamResultGenerator.Item("90000082", "X线摄影（胸部）"),
                new ExamResultGenerator.Item("90000083", "X线摄影（颈椎）")), ExamResultGenerator.ABNORMAL);
        assertTrue(multi.findings().contains("【X线摄影（颈椎）】"));
        var fallback = gen.text(List.of(new ExamResultGenerator.Item("99999999", "某检查")), ExamResultGenerator.CRITICAL);
        assertEquals("A", fallback.flag(), "no critical template → abnormal");
        assertFalse(gen.hasPanel("90000078"));
    }
}
