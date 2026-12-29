package com.his.asset;

import com.his.asset.AssetEntities.Asset;
import com.his.asset.AssetEntities.Dep;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 平均年限法计算：月折旧、尾差、提足停止、补提、报废当月照提。 */
class DepreciationCalcTest {
    private final AssetMappers.DepMapper deps = Mockito.mock(AssetMappers.DepMapper.class);
    private final DepreciationService svc = new DepreciationService(null, deps, null, null, null);

    private static Asset asset(String value, String rate, int life, LocalDate start) {
        Asset a = new Asset();
        a.setId(1L);
        a.setCategoryId(2L);
        a.setUseDeptId(300L);
        a.setOriginalValue(new BigDecimal(value));
        a.setResidualRate(new BigDecimal(rate));
        a.setLifeMonths(life);
        a.setStartDate(start);
        a.setAccDep(BigDecimal.ZERO);
        a.setDepMonths(0);
        a.setInitDepMonths(0);
        a.setInitDepAmount(BigDecimal.ZERO);
        return a;
    }

    @Test
    void monthlyAndRemainder() {
        // 10000 × 0.95 = 9500，÷ 36 = 263.89；最后一个月补尾差 9500 − 263.89 × 35 = 263.85
        Asset a = asset("10000.00", "0.05", 36, LocalDate.of(2023, 1, 15));
        assertEquals(new BigDecimal("263.89"), DepreciationService.monthly(a));
        List<Dep> rows = svc.catchUp(a, "2026-12", 411L);
        assertEquals(36, rows.size());
        assertEquals("2023-02", rows.getFirst().getPeriod());
        assertEquals("2026-01", rows.getLast().getPeriod());
        assertEquals(new BigDecimal("263.85"), rows.getLast().getAmount());
        assertEquals(0, a.getAccDep().compareTo(new BigDecimal("9500.00")));
        assertEquals(0, rows.getLast().getNetAfter().compareTo(new BigDecimal("500.00")));
        assertEquals(36, a.getDepMonths());
        assertTrue(DepreciationService.fullyDepreciated(a));
        assertTrue(svc.catchUp(a, "2027-06", 411L).isEmpty());
    }

    @Test
    void startsNextMonthAndCatchesUp() {
        Asset a = asset("1200.00", "0", 12, LocalDate.of(2026, 10, 31));
        assertTrue(svc.catchUp(a, "2026-10", 411L).isEmpty(), "当月新增当月不提");
        List<Dep> rows = svc.catchUp(a, "2026-12", 411L);
        assertEquals(List.of("2026-11", "2026-12"), rows.stream().map(Dep::getPeriod).toList());
        assertEquals(0, a.getAccDep().compareTo(new BigDecimal("200.00")));
        assertEquals("2026-12", a.getLastDepPeriod());
        assertEquals(300L, rows.getFirst().getDeptId());
        assertTrue(svc.catchUp(a, "2026-12", 411L).isEmpty(), "重复计提不重复");
    }

    @Test
    void idleChargedToManageDeptAndOpeningContinues() {
        Asset a = asset("6000.00", "0.05", 60, LocalDate.of(2024, 3, 1));
        a.setUseDeptId(null);
        a.setInitDepMonths(20);
        a.setDepMonths(20);
        a.setInitDepAmount(new BigDecimal("1900.00"));
        a.setAccDep(new BigDecimal("1900.00"));
        a.setInitDepPeriod("2025-11");
        a.setLastDepPeriod("2025-11");
        List<Dep> rows = svc.catchUp(a, "2026-01", 411L);
        assertEquals(2, rows.size());
        assertEquals("2025-12", rows.getFirst().getPeriod());
        assertEquals(411L, rows.getFirst().getDeptId());
        assertEquals(22, rows.getLast().getMonthNo());
        assertEquals(0, a.getAccDep().compareTo(new BigDecimal("2090.00")));
    }

    @Test
    void scrapStopsAtScrapMonth() {
        Asset a = asset("3000.00", "0", 30, LocalDate.of(2026, 1, 10));
        a.setScrapDate(LocalDate.of(2026, 4, 20));
        List<Dep> rows = svc.catchUp(a, "2026-12", 411L);
        assertEquals(List.of("2026-02", "2026-03", "2026-04"), rows.stream().map(Dep::getPeriod).toList());
    }

    @Test
    void basePeriodIgnoresStaleOpening() {
        Asset a = asset("100.00", "0", 10, LocalDate.of(2026, 5, 1));
        assertEquals("2026-05", DepreciationService.basePeriod(a));
        a.setLastDepPeriod("2026-07");
        assertEquals("2026-07", DepreciationService.basePeriod(a));
    }
}
