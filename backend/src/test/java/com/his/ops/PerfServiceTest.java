package com.his.ops;

import com.his.billing.BillingStatsService;
import com.his.billing.BillingStatsService.IncomeRow;
import com.his.common.exception.BizException;
import com.his.ipd.IpdStatsService;
import com.his.ipd.IpdStatsService.AdmissionRow;
import com.his.ipd.IpdStatsService.StayRow;
import com.his.opd.OpdStatsService;
import com.his.opd.OpdStatsService.VisitRow;
import com.his.ops.PerfEntities.*;
import com.his.org.Dept;
import com.his.org.StaffService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 绩效：指标取数（病区并入、退费冲减、只算医疗服务收入）、规则适用范围、考核得分、奖惩、合计。 */
class PerfServiceTest {
    RuleMapper rules = mock(RuleMapper.class);
    PeriodMapper periods = mock(PeriodMapper.class);
    LineMapper lines = mock(LineMapper.class);
    AdjustMapper adjusts = mock(AdjustMapper.class);
    OpdStatsService opd = mock(OpdStatsService.class);
    IpdStatsService ipd = mock(IpdStatsService.class);
    BillingStatsService billing = mock(BillingStatsService.class);
    CostService cost = mock(CostService.class);
    OpsNames names = mock(OpsNames.class);
    PerfService svc;
    static final long MED = 100, WARD = 200, LAB = 300, DOC = 9;
    // 上月：12 月 → 11 月
    String period = "2026-11";

    private static Dept dept(long id, String cat, String unit, Long parent) {
        Dept d = new Dept();
        d.setId(id); d.setCode("D" + id); d.setName("科" + id); d.setDeptCategory(cat); d.setUnitType(unit); d.setParentId(parent); d.setStatus(1);
        return d;
    }

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(LocalDateTime.of(2026, 12, 27, 10, 0).atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault());
        svc = new PerfService(rules, periods, lines, adjusts, opd, ipd, billing, cost, names, mock(StaffService.class), Optional.of(clock));
        Map<Long, Dept> ds = Map.of(MED, dept(MED, "CLINICAL", "DEPT", null), WARD, dept(WARD, "CLINICAL", "WARD", MED), LAB, dept(LAB, "MEDTECH", "EXEC", null));
        when(names.dept(any())).thenAnswer(a -> ds.get((Long) a.getArgument(0)));
        when(names.unit(any())).thenAnswer(a -> { Long id = a.getArgument(0); return id != null && id == WARD ? MED : id; });
        when(names.unitClass(any())).thenAnswer(a -> { Dept d = ds.get((Long) a.getArgument(0)); return d == null ? "ADMIN" : d.getDeptCategory(); });
        when(names.deptName(any())).thenAnswer(a -> "科" + a.getArgument(0));
        when(names.staffName(any())).thenReturn("医生");
        when(cost.report(any())).thenReturn(new CostService.Report(period, null, true, CostService.CATEGORIES, List.of(), Map.of(), BigDecimal.ZERO, Map.of(),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, List.of()));
    }

    @Test
    void basesFromSources() {
        LocalDate d = LocalDate.of(2026, 11, 3);
        when(opd.visits(any(), any())).thenReturn(List.of(new VisitRow(d, MED, DOC, "GENERAL", false, 10, 9, 1, 0)));
        // 住院：11-01 入院、11-04 08:00 出院（病区记录），11-01..11-03 24 时在床 3 天
        when(ipd.admissions(any(), any())).thenReturn(List.of(new AdmissionRow(1L, MED, WARD, DOC, LocalDateTime.of(2026, 11, 1, 9, 0),
                LocalDateTime.of(2026, 11, 4, 8, 0), "SETTLED")));
        when(ipd.stays(any(), any())).thenReturn(List.of(new StayRow(1L, MED, WARD, LocalDateTime.of(2026, 11, 1, 9, 0), LocalDateTime.of(2026, 11, 4, 8, 0))));
        when(billing.income(any(), any())).thenReturn(List.of(
                new IncomeRow(d, "OP", "X", MED, MED, DOC, "TREAT", "C", "c", "n", BigDecimal.ONE, new BigDecimal("200.00"), new BigDecimal("20.00")),
                new IncomeRow(d, "OP", "X", MED, 400L, DOC, "WESTERN", "D", "c", "n", BigDecimal.ONE, new BigDecimal("500.00"), BigDecimal.ZERO),
                new IncomeRow(d, "OP", "X", MED, LAB, DOC, "LAB", "C", "c", "n", new BigDecimal("3"), new BigDecimal("90.00"), BigDecimal.ZERO),
                new IncomeRow(d, "OP", "X", MED, LAB, DOC, "LAB", "C", "c", "n", new BigDecimal("-1"), new BigDecimal("-30.00"), BigDecimal.ZERO)));
        PerfService.Bases b = svc.bases(period);
        assertEquals(0, b.dept.get("OP_VISITS").get(MED).compareTo(BigDecimal.TEN));
        assertEquals(0, b.doctor.get("OP_VISITS").get(DOC).compareTo(BigDecimal.TEN));
        assertEquals(0, b.dept.get("DISCHARGES").get(MED).compareTo(BigDecimal.ONE));
        assertEquals(0, b.dept.get("BED_DAYS").get(MED).compareTo(BigDecimal.valueOf(3)), "病区床日并入内科");
        assertEquals(0, b.dept.get("SERVICE_REVENUE").get(MED).compareTo(new BigDecimal("180.00")), "只算医疗服务收入，扣优惠，不含药品、检验");
        assertEquals(0, b.dept.get("MEDTECH_ITEMS").get(LAB).compareTo(BigDecimal.valueOf(2)), "检验 3 项退 1 项");
        assertNull(b.dept.get("SURPLUS"), "成本未计算时没有结余");
    }

    @Test
    void sheetScoreAdjustAndTotals() {
        Line l1 = line(1L, "R01", "OP_VISITS", "DEPT", MED, null, "100", "5", "500.00");
        Line l2 = line(2L, "R04", "SERVICE_REVENUE", "DEPT", MED, null, "10000", "6", "600.00");
        Line l3 = line(3L, "R05", "MEDTECH_ITEMS", "DEPT", LAB, null, "50", "3", "150.00");
        Line l4 = line(4L, "R11", "OP_VISITS", "DOCTOR", MED, DOC, "40", "2", "80.00");
        when(lines.selectList(any())).thenReturn(List.of(l1, l2, l3, l4));
        when(adjusts.selectList(any())).thenReturn(List.of(adj("SCORE", MED, null, "90"), adj("AMOUNT", MED, null, "-50"), adj("AMOUNT", MED, DOC, "20")));
        PerfService.Sheet s = svc.sheet(period);
        assertEquals(3, s.deptCols().size());
        assertEquals(1, s.staffCols().size());
        PerfService.DeptRow med = s.depts().stream().filter(d -> d.deptId() == MED).findFirst().orElseThrow();
        assertEquals(0, med.subtotal().compareTo(new BigDecimal("1100.00")));
        assertEquals(0, med.scored().compareTo(new BigDecimal("990.00")), "× 90%");
        assertEquals(0, med.deptTotal().compareTo(new BigDecimal("940.00")), "− 50 科室扣罚");
        assertEquals(0, med.personal().compareTo(new BigDecimal("100.00")), "医生 80 + 奖励 20");
        assertEquals(0, med.total().compareTo(new BigDecimal("1040.00")));
        PerfService.DeptRow lab = s.depts().stream().filter(d -> d.deptId() == LAB).findFirst().orElseThrow();
        assertEquals(0, lab.score().compareTo(new BigDecimal("100")), "默认 100");
        assertEquals(0, s.total().compareTo(new BigDecimal("1190.00")));
        assertEquals(0, s.deptTotal().add(s.personalTotal()).compareTo(s.total()));
        assertEquals("CLINICAL", s.depts().get(0).cls(), "临床排在医技前");
    }

    @Test
    void amountRounding() {
        assertEquals(new BigDecimal("12.35"), PerfService.amount(new BigDecimal("205.83"), new BigDecimal("6"), true));
        assertEquals(new BigDecimal("37.50"), PerfService.amount(new BigDecimal("7.5"), new BigDecimal("5"), false));
    }

    @Test
    void ruleValidation() {
        assertThrows(BizException.class, () -> svc.saveRule(null, form("R99", "MEDTECH_ITEMS", "DOCTOR", "1")), "医技工作量不能按医生");
        assertThrows(BizException.class, () -> svc.saveRule(null, form("R99", "SERVICE_REVENUE", "DEPT", "120")), "比例不超过 100");
        assertThrows(BizException.class, () -> svc.saveRule(null, form("R99", "DRUG_REVENUE", "DEPT", "1")), "不提供药品收入指标");
        assertThrows(BizException.class, () -> svc.saveRule(null, form("", "OP_VISITS", "DEPT", "1")));
        assertThrows(BizException.class, () -> svc.saveRule(null, form("R99", "OP_VISITS", "DEPT", "-1")));
    }

    private static PerfService.RuleForm form(String code, String ind, String target, String rate) {
        return new PerfService.RuleForm(code, "规则", null, ind, target, null, null, new BigDecimal(rate), 1, 1, null);
    }

    private Line line(Long ruleId, String code, String ind, String target, long dept, Long staff, String base, String rate, String amount) {
        Line l = new Line();
        l.setPeriod(period); l.setRuleId(ruleId); l.setRuleCode(code); l.setRuleName(code); l.setIndicator(ind); l.setTarget(target);
        l.setDeptId(dept); l.setStaffId(staff); l.setBase(new BigDecimal(base)); l.setRate(new BigDecimal(rate)); l.setAmount(new BigDecimal(amount));
        return l;
    }

    private Adjust adj(String kind, long dept, Long staff, String v) {
        Adjust a = new Adjust();
        a.setId(new Random().nextLong()); a.setPeriod(period); a.setKind(kind); a.setDeptId(dept); a.setStaffId(staff); a.setValue(new BigDecimal(v)); a.setReason("r");
        return a;
    }
}
