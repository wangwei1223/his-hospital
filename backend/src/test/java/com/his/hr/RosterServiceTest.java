package com.his.hr;

import com.his.common.exception.BizException;
import com.his.hr.HrEntities.*;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.StaffService;
import com.his.org.StaffService.StaffVO;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 排班：跨午夜班次区间、重叠判断、班次校验、跨科室冲突、休息不足 / 超工时 / 人数不足提醒、数据范围。 */
class RosterServiceTest {
    ShiftMapper shifts = mock(ShiftMapper.class);
    WeekMapper weeks = mock(WeekMapper.class);
    ItemMapper items = mock(ItemMapper.class);
    StaffService staff = mock(StaffService.class);
    DeptService depts = mock(DeptService.class);
    HrProfileService profiles = mock(HrProfileService.class);
    ParamService params = mock(ParamService.class);
    RosterService svc = new RosterService(shifts, weeks, items, staff, depts, profiles, params);

    static final long WARD = 200, ER = 105, NURSE = 7, A = 1, P = 2, N = 3, R = 4;
    static final LocalDate MON = LocalDate.of(2027, 1, 4);

    static Shift shift(long id, String code, String kind, String start, String end, int hours, int min) {
        Shift s = new Shift();
        s.setId(id); s.setCode(code); s.setAbbr(code); s.setName(code); s.setKind(kind); s.setStartTime(start); s.setEndTime(end);
        s.setHours(BigDecimal.valueOf(hours)); s.setMinStaff(min); s.setSortNo((int) id); s.setStatus(1);
        return s;
    }

    static RosterItem item(long dept, LocalDate date, long staffId, long shiftId) {
        RosterItem i = new RosterItem();
        i.setDeptId(dept); i.setWeekStart(RosterService.monday(date)); i.setDutyDate(date); i.setStaffId(staffId); i.setShiftId(shiftId);
        return i;
    }

    static StaffVO nurse(long id) {
        return new StaffVO(id, "N" + id, "护士" + id, null, "2", null, WARD, "NURSE", null, null, null, "NONE", null, null, null, null, 1, null);
    }

    void login(Set<String> perms, Set<Long> scope) {
        SessionUser u = new SessionUser(1L, 1L, "hn", "护士长", 99L, Set.of(), Set.of(), perms, scope, "zh-CN", false, "127.0.0.1", LocalDateTime.now(), false);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(u, "t", List.of()));
    }

    @BeforeEach
    void setUp() {
        when(shifts.selectList(any())).thenReturn(List.of(shift(A, "A", "WORK", "08:00", "16:00", 8, 2), shift(P, "P", "WORK", "16:00", "00:00", 8, 1),
                shift(N, "N", "WORK", "00:00", "08:00", 8, 1), shift(R, "R", "REST", null, null, 0, 0)));
        when(params.getInt(eq("hr.maxWeekHours"), anyInt())).thenReturn(40);
        when(params.getInt(eq("hr.minRestHours"), anyInt())).thenReturn(8);
        when(staff.findVO(NURSE)).thenReturn(nurse(NURSE));
        Dept d = new Dept();
        d.setId(ER); d.setName("急诊科"); d.setUnitType("DEPT"); d.setStatus(1);
        when(depts.get(ER)).thenReturn(d);
        Dept w = new Dept();
        w.setId(WARD); w.setName("内科病区"); w.setUnitType("WARD"); w.setStatus(1);
        when(depts.get(WARD)).thenReturn(w);
        when(profiles.nurseLevels(any())).thenReturn(Map.of());
    }

    @AfterEach
    void tearDown() { SecurityContextHolder.clearContext(); }

    @Test
    void crossMidnightIntervalsAndOverlap() {
        Shift p = shift(P, "P", "WORK", "16:00", "00:00", 8, 1), n = shift(N, "N", "WORK", "00:00", "08:00", 8, 1),
                night = shift(9, "X", "WORK", "20:00", "08:00", 12, 0);
        LocalDateTime[] pi = RosterService.interval(MON, p);
        assertEquals(MON.plusDays(1).atStartOfDay(), pi[1]);
        LocalDateTime[] xi = RosterService.interval(MON, night);
        assertEquals(MON.plusDays(1).atTime(8, 0), xi[1]);
        // 周一 20:00-周二 08:00 与周二 00:00-08:00 重叠；与周一小夜重叠；小夜与次日大夜首尾相接不重叠
        assertTrue(RosterService.overlap(xi, RosterService.interval(MON.plusDays(1), n)));
        assertTrue(RosterService.overlap(xi, pi));
        assertFalse(RosterService.overlap(pi, RosterService.interval(MON.plusDays(1), n)));
        assertEquals(LocalDate.of(2027, 1, 4), RosterService.monday(LocalDate.of(2027, 1, 10)));
    }

    @Test
    void shiftValidation() {
        var ok = new RosterService.ShiftForm("E", "早", "E", "早班", "Early", "WORK", "07:00", "15:00", BigDecimal.valueOf(8), "#3366CC", 1, 5, 1);
        when(shifts.selectById(any())).thenAnswer(a -> { Shift s = shift(10, "E", "WORK", "07:00", "15:00", 8, 1); return s; });
        assertEquals("E", svc.saveShift(null, ok).code());
        assertThrows(BizException.class, () -> svc.saveShift(null, new RosterService.ShiftForm("早", "早", null, "早班", null, "WORK", "07:00", "15:00",
                BigDecimal.valueOf(8), null, 1, 5, 1)));                       // 编码须 ASCII
        assertThrows(BizException.class, () -> svc.saveShift(null, new RosterService.ShiftForm("E", "早", null, "早班", null, "WORK", null, "15:00",
                BigDecimal.valueOf(8), null, 1, 5, 1)));                       // 上班须有时间
        assertThrows(BizException.class, () -> svc.saveShift(null, new RosterService.ShiftForm("E", "早", null, "早班", null, "WORK", "07:00", "15:00",
                BigDecimal.ZERO, null, 1, 5, 1)));                             // 上班工时 > 0
        assertThrows(BizException.class, () -> svc.saveShift(null, new RosterService.ShiftForm("E", "早", null, "早班", null, "WORK", "07:00", "15:00",
                BigDecimal.valueOf(8), "red", 1, 5, 1)));                      // 颜色
        when(shifts.selectOne(any())).thenReturn(shift(A, "A", "WORK", "08:00", "16:00", 8, 2));
        assertThrows(BizException.class, () -> svc.saveShift(null, new RosterService.ShiftForm("A", "白", null, "白班", null, "WORK", "08:00", "16:00",
                BigDecimal.valueOf(8), null, 1, 5, 1)));                       // 编码重复
    }

    @Test
    void setCellRejectsMixedAndCrossDeptConflict() {
        login(Set.of("hr:roster", "hr:roster:edit"), Set.of(WARD));
        // 休息与上班不能同日
        assertThrows(BizException.class, () -> svc.setCell(new RosterService.CellForm(WARD, MON, NURSE, MON, List.of(A, R))));
        // 周一在急诊排了大夜（00-08），病区再排白班不冲突；在急诊排了白班，病区再排白班冲突
        when(items.selectList(any())).thenReturn(List.of(item(ER, MON, NURSE, A)));
        BizException e = assertThrows(BizException.class, () -> svc.setCell(new RosterService.CellForm(WARD, MON, NURSE, MON, List.of(A))));
        assertEquals("hr.roster.conflict", e.getMessage());
        // 急诊周一休息 → 病区当天不能再排班
        when(items.selectList(any())).thenReturn(List.of(item(ER, MON, NURSE, R)));
        assertThrows(BizException.class, () -> svc.setCell(new RosterService.CellForm(WARD, MON, NURSE, MON, List.of(P))));
        // 数据范围外的科室不能编辑
        assertThrows(BizException.class, () -> svc.setCell(new RosterService.CellForm(ER, MON, NURSE, MON, List.of(A))));
        verify(items, never()).insert(any(RosterItem.class));
    }

    @Test
    void weekWarnings() {
        login(Set.of("hr:roster", "hr:roster:edit"), Set.of());
        when(staff.listAll(isNull(), eq(WARD), eq("NURSE"), eq(1))).thenReturn(List.of(nurse(NURSE)));
        // 周一小夜（16-24）→ 周二白班（08-16）仅休息 8 小时（不提醒）；周二白班 → 周二小夜？不允许重叠，这里用周三大夜（00-08）→ 周三白班（08-16）休息 0 小时
        List<RosterItem> own = new ArrayList<>(List.of(item(WARD, MON, NURSE, P), item(WARD, MON.plusDays(1), NURSE, A),
                item(WARD, MON.plusDays(2), NURSE, N), item(WARD, MON.plusDays(2), NURSE, A)));
        for (int k = 3; k < 7; k++) own.add(item(WARD, MON.plusDays(k), NURSE, A));   // 共 8 个班 = 64 小时
        RosterWeek w = new RosterWeek();
        w.setDeptId(WARD); w.setWeekStart(MON); w.setStatus("DRAFT");
        when(weeks.selectOne(any())).thenReturn(w);
        // 第 1 次 selectList = 本科室本周；第 2 次 = 其他科室；第 3 次 = 上周日
        when(items.selectList(any())).thenReturn(own, List.of(), List.of());
        RosterService.Week wk = svc.week(WARD, MON.plusDays(3));
        assertEquals(MON, wk.weekStart());
        RosterService.Member m = wk.members().get(0);
        assertEquals(0, new BigDecimal("64.00").compareTo(m.hours()));
        assertTrue(m.warns().stream().anyMatch(x -> "OVER_HOURS".equals(x.code())));
        assertTrue(m.warns().stream().anyMatch(x -> "REST_SHORT".equals(x.code()) && MON.plusDays(2).equals(x.date())));
        assertFalse(m.warns().stream().anyMatch(x -> "REST_SHORT".equals(x.code()) && MON.plusDays(1).equals(x.date())));
        // 白班最少 2 人，每天只有 1 人 → 7 天不足（周一没有白班 0 人）；小夜、大夜最少 1 人，只有一天有人
        assertEquals(7, wk.shortages().stream().filter(s -> s.shiftId() == A).count());
        assertEquals(6, wk.shortages().stream().filter(s -> s.shiftId() == P).count());
        assertTrue(wk.editable());
    }
}
