package com.his.ops;

import com.his.asset.DepreciationService;
import com.his.billing.BillingStatsService;
import com.his.billing.BillingStatsService.IncomeRow;
import com.his.ops.CostEntities.CostItem;
import com.his.org.Dept;
import com.his.org.StaffService;
import com.his.pharmacy.PharmacyCostService;
import com.his.store.StoreCostService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 成本核算：病区并入科室、三级分摊（行政按人数、后勤按收入、医技按开单收入）、尾差、合计守恒。 */
class CostServiceTest {
    CostEntities.PeriodMapper periods = mock(CostEntities.PeriodMapper.class);
    CostEntities.ItemMapper items = mock(CostEntities.ItemMapper.class);
    BillingStatsService billing = mock(BillingStatsService.class);
    StaffService staff = mock(StaffService.class);
    OpsNames names = mock(OpsNames.class);
    CostService svc;
    String period = YearMonth.now().minusMonths(1).toString();

    static final long MED = 100, SUR = 101, WARD = 200, LAB = 300, STORE = 411, FIN = 602;

    private static Dept dept(long id, String cat, String unit, Long parent) {
        Dept d = new Dept();
        d.setId(id); d.setCode("D" + id); d.setName("科" + id); d.setDeptCategory(cat); d.setUnitType(unit); d.setParentId(parent); d.setStatus(1);
        return d;
    }

    private CostItem item(long dept, String cat, String amount) {
        CostItem i = new CostItem();
        i.setId(new Random().nextLong()); i.setPeriod(period); i.setDeptId(dept); i.setCategory(cat); i.setSource("MANUAL"); i.setAmount(new BigDecimal(amount));
        return i;
    }

    private static IncomeRow inc(long order, long exec, String net) {
        return new IncomeRow(LocalDate.now(), "OP", "X", order, exec, null, "TREAT", "C", "c", "n", BigDecimal.ONE, new BigDecimal(net), BigDecimal.ZERO);
    }

    @BeforeEach
    void setUp() {
        svc = new CostService(periods, items, mock(PharmacyCostService.class), mock(StoreCostService.class), mock(DepreciationService.class), billing, staff, names);
        Map<Long, Dept> ds = new HashMap<>();
        for (Dept d : List.of(dept(MED, "CLINICAL", "DEPT", null), dept(SUR, "CLINICAL", "DEPT", null), dept(WARD, "CLINICAL", "WARD", MED),
                dept(LAB, "MEDTECH", "EXEC", null), dept(STORE, "LOGISTICS", "WAREHOUSE", null), dept(FIN, "ADMIN", "DEPT", null)))
            ds.put(d.getId(), d);
        when(names.dept(any())).thenAnswer(a -> { Long id = a.getArgument(0); return id == null ? null : ds.get(id); });
        when(names.unit(any())).thenAnswer(a -> {
            Long id = a.getArgument(0);
            Dept d = id == null ? null : ds.get(id);
            return d != null && "WARD".equals(d.getUnitType()) && d.getParentId() != null ? d.getParentId() : id;
        });
        when(names.unitClass(any())).thenAnswer(a -> { Long id = a.getArgument(0); Dept d = id == null ? null : ds.get(id); return d == null ? "ADMIN" : d.getDeptCategory(); });
        when(names.allDepts()).thenReturn(ds.values());
        when(names.deptName(any())).thenAnswer(a -> "科" + a.getArgument(0));
        // 人数：内科 3 + 病区 1 = 4，外科 2，检验 2，物资库 1，财务 1
        when(staff.activeCountByDept()).thenReturn(Map.of(MED, 3, WARD, 1, SUR, 2, LAB, 2, STORE, 1, FIN, 1));
        // 收入：内科自身 600、外科自身 200；检验科执行、内科开单 300、外科开单 100
        when(billing.income(any(), any())).thenReturn(List.of(inc(MED, MED, "600"), inc(SUR, SUR, "200"), inc(MED, LAB, "300"), inc(SUR, LAB, "100")));
    }

    @Test
    void stepDownAllocation() {
        when(items.selectList(any())).thenReturn(List.of(
                item(FIN, "PERSONNEL", "900.00"),        // 行政 → 后勤 1、医技 2、临床（内科 4、外科 2）按人数 1:2:4:2
                item(STORE, "OTHER", "100.00"),          // 后勤 + 行政分来的 → 医技 400、内科 600、外科 200 按收入
                item(LAB, "MATERIAL", "300.00"),         // 医技 → 内科 300 : 外科 100
                item(WARD, "DRUG", "50.00"), item(MED, "DRUG", "150.00"), item(SUR, "PERSONNEL", "80.00")));
        CostService.Report r = svc.report(period);
        Map<Long, CostService.UnitLine> u = new HashMap<>();
        r.units().forEach(x -> u.put(x.deptId(), x));
        assertFalse(u.containsKey(WARD), "病区并入内科");
        assertEquals(0, u.get(MED).direct().get("DRUG").compareTo(new BigDecimal("200.00")));
        assertEquals(4, u.get(MED).headcount());
        // 行政 900 按 1:2:4:2 → 后勤 100、医技 200、内科 400、外科 200
        assertEquals(0, u.get(MED).fromAdmin().compareTo(new BigDecimal("400.00")));
        assertEquals(0, u.get(SUR).fromAdmin().compareTo(new BigDecimal("200.00")));
        // 后勤（其他 100 + 人员 100）逐项目按 医技执行 400 : 内科自身 600 : 外科自身 200 分：每项 33.33 / 50.00 / 16.67，尾差归内科
        assertEquals(0, u.get(MED).fromLogistics().compareTo(new BigDecimal("100.00")));
        assertEquals(0, u.get(SUR).fromLogistics().compareTo(new BigDecimal("33.34")));
        // 医技 300 + 200 + 66.66 = 566.66，按 300 : 100 → 内科 425.00、外科 141.66
        BigDecimal medFromLab = u.get(MED).fromMedtech(), surFromLab = u.get(SUR).fromMedtech();
        assertEquals(0, medFromLab.add(surFromLab).compareTo(new BigDecimal("566.66")), medFromLab + " + " + surFromLab);
        assertEquals(0, medFromLab.compareTo(new BigDecimal("425.00")), medFromLab.toString());
        // 守恒：直接成本合计 = 临床全成本合计 + 未分摊
        assertEquals(0, r.directTotal().compareTo(new BigDecimal("1580.00")));
        assertEquals(0, r.clinicalFullTotal().add(r.unallocated()).compareTo(r.directTotal()));
        assertEquals(0, r.unallocated().signum());
        // 全成本按项目：行政的人员经费也分到临床
        BigDecimal personnel = u.get(MED).full().get("PERSONNEL").add(u.get(SUR).full().get("PERSONNEL"));
        assertEquals(0, personnel.compareTo(new BigDecimal("980.00")), "900 行政 + 80 外科: " + personnel + " " + u.get(MED).full() + " " + u.get(SUR).full());
        // 收入、结余
        assertEquals(0, u.get(MED).revenue().compareTo(new BigDecimal("900")));
        assertEquals(0, u.get(MED).balance().compareTo(u.get(MED).revenue().subtract(u.get(MED).fullTotal())));
        assertEquals(0, r.clinicalRevenue().compareTo(new BigDecimal("1200")));
    }

    @Test
    void noReceiversLeavesUnallocated() {
        when(staff.activeCountByDept()).thenReturn(Map.of());
        when(billing.income(any(), any())).thenReturn(List.of());
        when(items.selectList(any())).thenReturn(List.of(item(FIN, "OTHER", "10.00"), item(MED, "DRUG", "5.00")));
        CostService.Report r = svc.report(period);
        assertEquals(0, r.unallocated().compareTo(new BigDecimal("10.00")));
        assertEquals(0, r.clinicalFullTotal().compareTo(new BigDecimal("5.00")));
    }

    @Test
    void splitKeepsTotal() {
        Map<Long, BigDecimal> w = new LinkedHashMap<>();
        w.put(1L, BigDecimal.ONE); w.put(2L, BigDecimal.ONE); w.put(3L, BigDecimal.ONE);
        Map<Long, BigDecimal> s = CostService.split(new BigDecimal("100.00"), w);
        assertEquals(0, s.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(new BigDecimal("100.00")));
        Map<Long, BigDecimal> n = CostService.split(new BigDecimal("-0.05"), w);
        assertEquals(0, n.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(new BigDecimal("-0.05")));
    }

    @Test
    void futurePeriodRejected() {
        assertThrows(com.his.common.exception.BizException.class, () -> svc.report(YearMonth.now().plusMonths(1).toString()));
        assertThrows(com.his.common.exception.BizException.class, () -> svc.report("2026-1"));
    }
}
