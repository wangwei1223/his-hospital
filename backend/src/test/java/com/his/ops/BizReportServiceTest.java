package com.his.ops;

import com.his.billing.BillingStatsService;
import com.his.billing.BillingStatsService.IncomeRow;
import com.his.ipd.IpdStatsService;
import com.his.ipd.IpdStatsService.AdmissionRow;
import com.his.ipd.IpdStatsService.StayRow;
import com.his.ipd.IpdStatsService.WardBeds;
import com.his.opd.OpdStatsService;
import com.his.opd.OpdStatsService.VisitRow;
import com.his.org.Dept;
import com.his.system.service.ParamService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 经营报表口径：每日 24 时在床人数、开放床日、平均住院日、急诊科室、收入构成、上一期。 */
class BizReportServiceTest {
    static final LocalDate D1 = LocalDate.of(2026, 12, 1), D3 = LocalDate.of(2026, 12, 3);
    BillingStatsService billing = mock(BillingStatsService.class);
    OpdStatsService opd = mock(OpdStatsService.class);
    IpdStatsService ipd = mock(IpdStatsService.class);
    OpsNames names = mock(OpsNames.class);
    ParamService params = mock(ParamService.class);
    BizReportService svc;

    private static LocalDateTime at(int day, int h) { return LocalDateTime.of(2026, 12, day, h, 0); }
    private static BigDecimal b(String s) { return new BigDecimal(s); }

    @BeforeEach
    void setUp() {
        // 现在是 12-03 10:00：12-03 当天按当前时刻统计在床
        Clock clock = Clock.fixed(at(3, 10).atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault());
        svc = new BizReportService(billing, opd, ipd, names, params, Optional.of(clock));
        Dept er = new Dept();
        er.setId(105L);
        er.setCode("D0105");
        when(names.allDepts()).thenReturn(List.of(er));
        when(names.deptName(any())).thenReturn("科室");
        when(params.get(eq("ops.emergencyDepts"), anyString())).thenReturn("D0105");
        when(ipd.openBeds()).thenReturn(List.of(new WardBeds(200L, 10)));
        when(billing.income(any(), any())).thenReturn(List.of());
        when(billing.receipts(any(), any())).thenReturn(List.of());
        when(billing.ipVisitFees(any())).thenReturn(Map.of());
        when(opd.visits(any(), any())).thenReturn(List.of());
        when(ipd.admissions(any(), any())).thenReturn(List.of());
        when(ipd.stays(any(), any())).thenReturn(List.of());
    }

    @Test
    void bedDaysAlosAndUsage() {
        // A：11-30 入院，12-02 15:00 出院 → 12-01 24 时在床；住院 2 天
        // B：12-02 08:00 入院，在院 → 12-02 24 时、12-03（当前时刻）在床
        // C：12-03 09:00 入院、当天 09:30 出院 → 不跨 24 时，不计床日；住院计 1 天
        when(ipd.admissions(eq(D1.atStartOfDay()), any())).thenReturn(List.of(
                new AdmissionRow(1L, 100L, 200L, null, LocalDateTime.of(2026, 11, 30, 9, 0), at(2, 15), "SETTLED"),
                new AdmissionRow(2L, 100L, 200L, null, at(2, 8), null, "IN_WARD"),
                new AdmissionRow(3L, 100L, 200L, null, at(3, 9), LocalDateTime.of(2026, 12, 3, 9, 30), "DISCHARGED")));
        when(ipd.stays(eq(D1.atStartOfDay()), any())).thenReturn(List.of(
                new StayRow(1L, 100L, 200L, LocalDateTime.of(2026, 11, 30, 9, 0), at(2, 15)),
                new StayRow(2L, 100L, 200L, at(2, 8), null),
                new StayRow(3L, 100L, 200L, at(3, 9), LocalDateTime.of(2026, 12, 3, 9, 30))));
        when(billing.ipVisitFees(any())).thenReturn(Map.of(1L, new BillingStatsService.VisitFee(b("1000.00"), b("300.00")),
                3L, new BillingStatsService.VisitFee(b("200.00"), b("0.00"))));
        BizReportService.Overview o = svc.overview(D1, D3);
        BizReportService.Kpis k = o.kpis();
        assertEquals(3, k.occupiedBedDays(), "12-01:A, 12-02:B, 12-03(now):B");
        assertEquals(30, k.openBedDays(), "10 张床 × 3 天");
        assertEquals(0, k.bedUsage().compareTo(b("0.1000")));
        assertEquals(2, k.admissions(), "B、C 期间内入院，A 在期前");
        assertEquals(2, k.discharges());
        assertEquals(1, k.inHospital());
        assertEquals(0, k.alos().compareTo(b("1.5")), "(2 + 1) / 2");
        assertEquals(0, k.ipPerDischarge().compareTo(b("600.00")));
        assertEquals(0, k.ipDrugPerDischarge().compareTo(b("150.00")));
        assertEquals(0, k.turnover().compareTo(b("0.20")), "2 出院 ÷ 平均 10 张床");
        assertEquals("DAY", o.granularity());
        assertEquals(3, o.trend().size());
        assertEquals(1, o.trend().get(0).bedDays());
        assertEquals(LocalDate.of(2026, 11, 28), o.prevFrom());
        assertEquals(LocalDate.of(2026, 11, 30), o.prevTo());
        BizReportService.WardLine w = o.wards().getFirst();
        assertEquals(10, w.beds());
        assertEquals(3, w.occupiedBedDays());
    }

    @Test
    void futureDaysNotCountedAsOpenBedDays() {
        BizReportService.Kpis k = svc.overview(D1, LocalDate.of(2026, 12, 31)).kpis();
        assertEquals(30, k.openBedDays(), "只算到今天 12-03");
    }

    @Test
    void emergencyAndBooking() {
        when(opd.visits(eq(D1), eq(D3))).thenReturn(List.of(
                new VisitRow(D1, 100L, 9L, "GENERAL", true, 4, 3, 1, 1),
                new VisitRow(D1, 105L, 9L, "GENERAL", false, 2, 2, 0, 0),
                new VisitRow(D3, 100L, 8L, "EMERGENCY", false, 1, 1, 0, 0)));
        when(names.staffName(any())).thenReturn("医生");
        BizReportService.Overview o = svc.overview(D1, D3);
        BizReportService.Kpis k = o.kpis();
        assertEquals(7, k.opVisits());
        assertEquals(3, k.emergencyVisits(), "急诊科 2 + 急诊号 1");
        assertEquals(4, k.bookedVisits());
        assertEquals(0, k.bookedRate().compareTo(b("0.5714")));
        assertEquals(1, k.cancelled());
        assertEquals(2, o.doctors().size());
        assertEquals(6, o.doctors().getFirst().visits());
    }

    @Test
    void compositionAndRatios() {
        when(billing.income(eq(D1), eq(D3))).thenReturn(List.of(
                inc("OP", "WESTERN", "60.00", "0.00"), inc("OP", "MATERIAL", "10.00", "0.00"), inc("IP", "LAB", "20.00", "0.00"),
                inc("OP", "CONSULT", "12.00", "2.00")));
        BizReportService.Overview o = svc.overview(D1, D3);
        BizReportService.Kpis k = o.kpis();
        assertEquals(0, k.netIncome().compareTo(b("100.00")));
        assertEquals(0, k.drugRatio().compareTo(b("0.6000")));
        assertEquals(0, k.materialRatio().compareTo(b("0.1000")));
        assertEquals(0, k.examRatio().compareTo(b("0.2000")));
        assertEquals(0, k.serviceRatio().compareTo(b("0.1000")));
        assertEquals(4, o.composition().size());
        assertEquals(0, o.composition().stream().map(BizReportService.Composition::amount).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(b("100.00")));
    }

    private static IncomeRow inc(String kind, String fee, String amount, String disc) {
        return new IncomeRow(D1, kind, "X", 100L, 100L, 9L, fee, "CHARGE", "C", "n", BigDecimal.ONE, new BigDecimal(amount), new BigDecimal(disc));
    }
}
