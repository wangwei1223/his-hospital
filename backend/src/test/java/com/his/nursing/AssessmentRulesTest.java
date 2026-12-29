package com.his.nursing;

import com.his.nursing.NursingEntities.Assessment;
import com.his.nursing.NursingScales.Scale;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/** 护理评估量表分级与到期计算。 */
class AssessmentRulesTest {
    private static final LocalDateTime IN = LocalDateTime.of(2026, 12, 20, 10, 0);

    @Test
    void levelBoundaries() {
        Scale b = NursingScales.get("BRADEN");
        assertEquals("VERY_HIGH", b.level(9).code());
        assertEquals("HIGH", b.level(10).code());
        assertEquals("HIGH", b.level(12).code());
        assertEquals("MID", b.level(13).code());
        assertEquals("LOW", b.level(18).code());
        assertEquals("NONE", b.level(19).code());
        assertEquals("NONE", b.level(23).code());
        Scale m = NursingScales.get("MORSE");
        assertEquals("LOW", m.level(24).code());
        assertEquals("MID", m.level(25).code());
        assertEquals("HIGH", m.level(45).code());
        assertEquals("HIGH", m.level(125).code());
        Scale p = NursingScales.get("PAIN");
        assertEquals("NONE", p.level(0).code());
        assertEquals("MILD", p.level(3).code());
        assertEquals("MODERATE", p.level(4).code());
        assertEquals("SEVERE", p.level(7).code());
        Scale a = NursingScales.get("BARTHEL");
        assertEquals("SEVERE", a.level(40).code());
        assertEquals("MODERATE", a.level(41).code());
        assertEquals("MILD", a.level(99).code());
        assertEquals("NONE", a.level(100).code());
    }

    @Test
    void scaleRangesMatchItems() {
        for (String code : NursingScales.RISK_SCALES) {
            Scale s = NursingScales.get(code);
            int min = 0, max = 0;
            for (NursingScales.Item it : s.items()) {
                if (it.options() == null) { min += it.min(); max += it.max(); continue; }
                min += it.options().stream().mapToInt(NursingScales.Option::score).min().orElseThrow();
                max += it.options().stream().mapToInt(NursingScales.Option::score).max().orElseThrow();
            }
            assertEquals(s.minScore(), min, code);
            assertEquals(s.maxScore(), max, code);
            for (int v = min; v <= max; v++) assertNotNull(s.level(v), code + " " + v);
        }
        assertTrue(NursingScales.get("MORSE").items().get(2).accepts(30));
        assertFalse(NursingScales.get("MORSE").items().get(2).accepts(20));
        assertTrue(NursingScales.get("PAIN").items().getFirst().accepts(10));
        assertFalse(NursingScales.get("PAIN").items().getFirst().accepts(11));
    }

    private static Assessment last(LocalDateTime at, LocalDateTime next) {
        Assessment a = new Assessment();
        a.setId(1L);
        a.setAssessAt(at);
        a.setNextDueAt(next);
        a.setLevelCode("HIGH");
        return a;
    }

    @Test
    void initialDue() {
        var s = AssessmentService.state("BRADEN", null, IN, null, true, IN.plusHours(10), 24, 4);
        assertEquals("PLANNED", s.state());
        assertEquals(IN.plusHours(24), s.dueAt());
        assertEquals("INITIAL", s.reason());
        assertEquals("DUE", AssessmentService.state("BRADEN", null, IN, null, true, IN.plusHours(20), 24, 4).state());
        assertEquals("OVERDUE", AssessmentService.state("ADMISSION", null, IN, null, true, IN.plusHours(25), 24, 4).state());
        // 不在科（转科中 / 出院）不提醒
        assertEquals("DONE", AssessmentService.state("BRADEN", null, IN, null, false, IN.plusHours(25), 24, 4).state());
    }

    @Test
    void reassessAndTransfer() {
        LocalDateTime t1 = IN.plusHours(2);
        var s = AssessmentService.state("BRADEN", last(t1, t1.plusHours(24)), IN, null, true, IN.plusHours(30), 24, 4);
        assertEquals("OVERDUE", s.state());
        assertEquals("REASSESS", s.reason());
        assertEquals(3, s.risk());
        assertEquals("DONE", AssessmentService.state("MORSE", last(t1, null), IN, null, true, IN.plusDays(30), 24, 4).state());
        // 入院评估单做过一次就完成
        assertEquals("DONE", AssessmentService.state("ADMISSION", last(t1, null), IN, IN.plusDays(3), true, IN.plusDays(5), 24, 4).state());
        // 转入后量表须重评
        LocalDateTime tin = IN.plusDays(3);
        var tr = AssessmentService.state("MORSE", last(t1, null), IN, tin, true, tin.plusHours(1), 24, 4);
        assertEquals("TRANSFER_IN", tr.reason());
        assertEquals(tin.plusHours(24), tr.dueAt());
        assertEquals("PLANNED", tr.state());
        // 转入后已重评 → 按复评规则
        var after = AssessmentService.state("MORSE", last(tin.plusHours(2), tin.plusHours(26)), IN, tin, true, tin.plusHours(3), 24, 4);
        assertEquals("REASSESS", after.reason());
        // 从未评估过的转入患者：以转入时间起算
        var never = AssessmentService.state("PAIN", null, IN, tin, true, tin.plusHours(1), 24, 4);
        assertEquals("TRANSFER_IN", never.reason());
        assertEquals(tin.plusHours(24), never.dueAt());
    }
}
