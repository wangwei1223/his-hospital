package com.his.emr;

import com.his.emr.CaseEntities.EmrCase;
import com.his.emr.EmrCaseService.Line;
import com.his.emr.EmrCaseService.Score;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 终末质控计分、等级、归档阻碍项、统计。 */
class CaseScoreTest {
    private static BigDecimal b(String v) { return new BigDecimal(v); }

    private static Line line(long item, String pts, String max, int qty, boolean veto, String fix) {
        return new Line(item, b(pts), max == null ? null : b(max), qty, veto, fix);
    }

    @Test
    void noDefectsIsFullScoreGradeA() {
        Score s = EmrCaseService.score(List.of(), true, 90, 75);
        assertEquals(0, s.score().compareTo(b("100")));
        assertEquals("A", s.grade());
        assertFalse(s.veto());
    }

    @Test
    void deductionsMultiplyByQtyAndRespectItemCap() {
        // 项 1：每处 2 分 × 4 处 = 8，封顶 6；项 1 另一行 1 处 → 合计仍封顶 6；项 2：5 分不封顶
        Score s = EmrCaseService.score(List.of(
                line(1, "2", "6", 4, false, "PENDING"),
                line(1, "2", "6", 1, false, "NONE"),
                line(2, "5", null, 1, false, "NONE")), true, 90, 75);
        assertEquals(0, s.score().compareTo(b("89.0")));
        assertEquals("B", s.grade());
    }

    @Test
    void halfPointsAndFloorAtZero() {
        assertEquals(0, EmrCaseService.score(List.of(line(1, "0.5", null, 3, false, "NONE")), true, 90, 75).score().compareTo(b("98.5")));
        Score s = EmrCaseService.score(List.of(line(1, "60", null, 1, false, "NONE"), line(2, "60", null, 1, false, "NONE")), true, 90, 75);
        assertEquals(0, s.score().compareTo(BigDecimal.ZERO));
        assertEquals("C", s.grade());
    }

    @Test
    void vetoForcesGradeC() {
        Score s = EmrCaseService.score(List.of(line(1, "0", null, 1, true, "PENDING")), true, 90, 75);
        assertEquals(0, s.score().compareTo(b("100")));
        assertTrue(s.veto());
        assertEquals("C", s.grade());
    }

    @Test
    void finalScoreExcludesVerifiedButFirstScoreCountsAll() {
        List<Line> ls = List.of(line(1, "0", null, 1, true, "VERIFIED"), line(2, "5", null, 2, false, "VERIFIED"), line(3, "3", null, 1, false, "NONE"));
        Score first = EmrCaseService.score(ls, false, 90, 75);
        Score fin = EmrCaseService.score(ls, true, 90, 75);
        assertEquals(0, first.score().compareTo(b("87.0")));
        assertEquals("C", first.grade());           // 单项否决
        assertEquals(0, fin.score().compareTo(b("97.0")));
        assertEquals("A", fin.grade());              // 否决问题已整改复核
    }

    @Test
    void gradeBoundaries() {
        assertEquals("A", EmrCaseService.grade(b("90.0"), false, 90, 75));
        assertEquals("B", EmrCaseService.grade(b("89.9"), false, 90, 75));
        assertEquals("B", EmrCaseService.grade(b("75.0"), false, 90, 75));
        assertEquals("C", EmrCaseService.grade(b("74.9"), false, 90, 75));
        assertEquals("B", EmrCaseService.grade(b("90.0"), false, 95, 80));
    }

    @Test
    void archiveBlockers() {
        assertEquals(List.of(), EmrCaseService.blockers("PASSED", "CODED", 0, false));
        assertEquals(List.of(), EmrCaseService.blockers("ARCHIVED", "DRAFT", 3, true));
        assertEquals(List.of("QC_NOT_PASSED", "FP_NOT_CODED", "DOCS_UNFINISHED", "UNLOCK_PENDING"),
                EmrCaseService.blockers("NONE", "NONE", 1, true));
        assertEquals(List.of("FP_NOT_CODED"), EmrCaseService.blockers("PASSED", "SUBMITTED", 0, false));
    }

    private static EmrCase cs(String status, String first, String firstG, String score, String grade, int returns,
                              LocalDateTime discharged, LocalDateTime archived) {
        EmrCase c = new EmrCase();
        c.setStatus(status);
        c.setFirstScore(first == null ? null : b(first));
        c.setFirstGrade(firstG);
        c.setScore(score == null ? null : b(score));
        c.setGrade(grade);
        c.setReturnCount(returns);
        c.setDischargedAt(discharged);
        c.setArchivedAt(archived);
        return c;
    }

    @Test
    void statsCountGradesAndOnTimeArchiving() {
        LocalDateTime d = LocalDateTime.of(2026, 12, 1, 10, 0);
        var row = EmrCaseService.stat(1L, "内科", "IM", 5, List.of(
                cs("ARCHIVED", "85", "B", "95", "A", 1, d, d.plusDays(3)),
                cs("ARCHIVED", "92", "A", "92", "A", 0, d, d.plusDays(9)),       // 超期归档
                cs("RETURNED", "70", "C", "70", "C", 1, d, null),
                cs("SCORING", null, null, "100", "A", 0, d, null)), 7);
        assertEquals(5, row.discharged());
        assertEquals(3, row.reviewed());
        assertEquals(0, row.avgFirst().compareTo(b("82.3")));
        assertEquals(1, row.firstA());
        assertEquals(1, row.firstB());
        assertEquals(1, row.firstC());
        assertEquals(2, row.passed());
        assertEquals(2, row.finalA());
        assertEquals(0, row.avgFinal().compareTo(b("93.5")));
        assertEquals(2, row.returned());
        assertEquals(2, row.archived());
        assertEquals(1, row.archivedOnTime());
    }
}
