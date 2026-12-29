package com.his.hr;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.hr.HrEntities.*;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.StaffService;
import com.his.org.StaffService.StaffVO;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 护士排班（OPS-04）：按科室（病区、急诊等有护士的科室）按周排班。
 * <ul>
 *   <li>护士长（hr:roster:edit，数据范围内科室）编辑草稿、复制上周、发布；发布后护士可见，修改需先撤回（记原因）。</li>
 *   <li>禁止：同一人同一时段两个班（含跨科室支援、跨午夜班次）、同一天既请假 / 休息又上班。</li>
 *   <li>提醒：某班次人数少于最少人数、两个班之间休息少于 hr.minRestHours 小时、周工时超过 hr.maxWeekHours。</li>
 * </ul>
 */
@Service
public class RosterService {
    public static final List<String> KINDS = List.of("WORK", "REST", "LEAVE");
    static final String DRAFT = "DRAFT", PUBLISHED = "PUBLISHED";

    public record ShiftForm(String code, String abbr, String abbrEn, String name, String nameEn, String kind, String startTime, String endTime,
                            BigDecimal hours, String color, Integer minStaff, Integer sortNo, Integer status) {}
    public record ShiftVO(Long id, String code, String abbr, String abbrEn, String name, String nameEn, String kind, String startTime, String endTime,
                          BigDecimal hours, String color, Integer minStaff, Integer sortNo, Integer status) {}
    public record DeptOption(Long id, String code, String name, String nameEn, String unitType, boolean editable) {}
    public record Warn(String code, LocalDate date, String arg) {}
    public record Elsewhere(LocalDate date, Long deptId, String deptName, String deptNameEn, Long shiftId) {}
    public record Member(Long staffId, String code, String name, String nameEn, String titleCode, String nurseLevel, boolean home,
                         Map<String, List<Long>> cells, BigDecimal hours, List<Warn> warns, List<Elsewhere> elsewhere) {}
    public record Shortage(LocalDate date, Long shiftId, int count, int min) {}
    public record Week(Long deptId, String deptName, String deptNameEn, LocalDate weekStart, List<LocalDate> days, String status, boolean visible,
                       boolean editable, LocalDateTime publishedAt, String publishedName, String remark, List<ShiftVO> shifts, List<Member> members,
                       List<Shortage> shortages, int warnCount, int maxWeekHours, int minRestHours) {}
    public record CellForm(Long deptId, LocalDate weekStart, Long staffId, LocalDate date, List<Long> shiftIds) {}
    public record CopyResult(Week week, int copied, int skipped) {}
    public record MyItem(LocalDate date, Long deptId, String deptName, String deptNameEn, ShiftVO shift) {}

    private final ShiftMapper shifts;
    private final WeekMapper weeks;
    private final ItemMapper items;
    private final StaffService staff;
    private final DeptService depts;
    private final HrProfileService profiles;
    private final ParamService params;

    public RosterService(ShiftMapper shifts, WeekMapper weeks, ItemMapper items, StaffService staff, DeptService depts, HrProfileService profiles,
                         ParamService params) {
        this.shifts = shifts; this.weeks = weeks; this.items = items; this.staff = staff; this.depts = depts; this.profiles = profiles; this.params = params;
    }

    // ================================================================ 权限

    private static boolean inScope(SessionUser u, Long dept) {
        return u.scopeDeptIds() == null || u.scopeDeptIds().isEmpty() || u.scopeDeptIds().contains(dept);
    }

    private static boolean canEdit(Long dept) {
        SessionUser u = CurrentUser.get();
        return u.has("hr:roster:edit") && inScope(u, dept);
    }

    private static void requireView(Long dept) {
        if (dept == null || !inScope(CurrentUser.get(), dept)) throw new BizException("hr.roster.noScope");
    }

    private static void requireEdit(Long dept) {
        if (dept == null || !canEdit(dept)) throw new BizException("hr.roster.noScope");
    }

    // ================================================================ 班次

    public List<ShiftVO> shifts() {
        return shifts.selectList(new LambdaQueryWrapper<Shift>().orderByAsc(Shift::getSortNo).orderByAsc(Shift::getCode)).stream().map(RosterService::vo).toList();
    }

    private static boolean hhmm(String s) { return s != null && s.matches("([01]\\d|2[0-3]):[0-5]\\d"); }

    @Transactional
    public ShiftVO saveShift(Long id, ShiftForm f) {
        if (f == null) throw new BizException("error.validation");
        String code = f.code() == null ? "" : f.code().trim();
        if (!code.matches("[A-Za-z0-9]{1,8}")) throw new BizException("hr.shift.codeInvalid");
        String abbr = f.abbr() == null ? "" : f.abbr().trim();
        if (abbr.isEmpty() || abbr.length() > 4 || (f.abbrEn() != null && f.abbrEn().trim().length() > 4)) throw new BizException("hr.shift.abbrInvalid");
        String name = f.name() == null ? "" : f.name().trim();
        if (name.isEmpty() || name.length() > 30 || (f.nameEn() != null && f.nameEn().length() > 60)) throw new BizException("hr.shift.nameInvalid");
        if (!KINDS.contains(f.kind())) throw new BizException("hr.shift.kindInvalid");
        boolean work = "WORK".equals(f.kind());
        if (work && (!hhmm(f.startTime()) || !hhmm(f.endTime()) || f.startTime().equals(f.endTime()))) throw new BizException("hr.shift.timeInvalid");
        BigDecimal hours = f.hours() == null ? BigDecimal.ZERO : f.hours();
        if (hours.signum() < 0 || hours.compareTo(BigDecimal.valueOf(24)) > 0 || hours.scale() > 2 || (work && hours.signum() == 0))
            throw new BizException("hr.shift.hoursInvalid");
        if (f.color() != null && !f.color().isBlank() && !f.color().matches("#[0-9A-Fa-f]{6}")) throw new BizException("hr.shift.colorInvalid");
        int min = f.minStaff() == null ? 0 : f.minStaff();
        if (min < 0 || min > 50) throw new BizException("hr.shift.minInvalid");
        Shift dup = shifts.selectOne(new LambdaQueryWrapper<Shift>().eq(Shift::getCode, code));
        if (dup != null && !dup.getId().equals(id)) throw new BizException("hr.shift.codeExists", code);
        Shift s;
        if (id == null) s = new Shift();
        else if ((s = shifts.selectById(id)) == null) throw new BizException("hr.shift.notFound");
        s.setCode(code); s.setAbbr(abbr); s.setAbbrEn(f.abbrEn() == null || f.abbrEn().isBlank() ? null : f.abbrEn().trim());
        s.setName(name); s.setNameEn(f.nameEn() == null || f.nameEn().isBlank() ? null : f.nameEn().trim()); s.setKind(f.kind());
        s.setStartTime(work ? f.startTime() : null); s.setEndTime(work ? f.endTime() : null); s.setHours(hours.setScale(2, RoundingMode.HALF_UP));
        s.setColor(f.color() == null || f.color().isBlank() ? null : f.color()); s.setMinStaff(work ? min : 0);
        s.setSortNo(f.sortNo() == null ? 0 : f.sortNo()); s.setStatus(f.status() == null || f.status() == 1 ? 1 : 0);
        if (id == null) shifts.insert(s);
        else if (shifts.updateById(s) == 0) throw new BizException("error.concurrentUpdate");
        return vo(shifts.selectById(s.getId()));
    }

    // ================================================================ 科室

    /** 可排班的科室：病区，以及有在职护士的科室；限数据范围。 */
    public List<DeptOption> depts() {
        SessionUser u = CurrentUser.get();
        Set<Long> nurseDepts = staff.listAll(null, null, "NURSE", 1).stream().map(StaffVO::deptId).filter(Objects::nonNull).collect(Collectors.toSet());
        return depts.list(null, true).stream()
                .filter(d -> "WARD".equals(d.getUnitType()) || nurseDepts.contains(d.getId()))
                .filter(d -> inScope(u, d.getId()))
                .map(d -> new DeptOption(d.getId(), d.getCode(), d.getName(), d.getNameEn(), d.getUnitType(), canEdit(d.getId()))).toList();
    }

    // ================================================================ 周排班

    static LocalDate monday(LocalDate d) { return d.with(DayOfWeek.MONDAY); }

    private RosterWeek findWeek(Long dept, LocalDate ws) {
        return weeks.selectOne(new LambdaQueryWrapper<RosterWeek>().eq(RosterWeek::getDeptId, dept).eq(RosterWeek::getWeekStart, ws));
    }

    private RosterWeek draftWeek(Long dept, LocalDate ws) {
        RosterWeek w = findWeek(dept, ws);
        if (w == null) {
            w = new RosterWeek();
            w.setDeptId(dept); w.setWeekStart(ws); w.setStatus(DRAFT);
            weeks.insert(w);
            w = weeks.selectById(w.getId());   // 先读后改：刚插入的对象没有 version
        } else if (PUBLISHED.equals(w.getStatus())) throw new BizException("hr.roster.published");
        return w;
    }

    private Map<Long, Shift> shiftMap() {
        Map<Long, Shift> m = new HashMap<>();
        shifts.selectList(null).forEach(s -> m.put(s.getId(), s));
        return m;
    }

    /** 上班班次的起止时刻（结束不晚于开始表示跨午夜）。 */
    static LocalDateTime[] interval(LocalDate date, Shift s) {
        LocalDateTime a = date.atTime(LocalTime.parse(s.getStartTime())), b = date.atTime(LocalTime.parse(s.getEndTime()));
        if (!b.isAfter(a)) b = b.plusDays(1);
        return new LocalDateTime[]{a, b};
    }

    static boolean overlap(LocalDateTime[] x, LocalDateTime[] y) { return x[0].isBefore(y[1]) && y[0].isBefore(x[1]); }
    static boolean work(Shift s) { return "WORK".equals(s.getKind()); }

    public Week week(Long dept, LocalDate date) {
        requireView(dept);
        Dept d = depts.get(dept);
        LocalDate ws = monday(date == null ? LocalDate.now() : date), we = ws.plusDays(6);
        RosterWeek w = findWeek(dept, ws);
        boolean editable = canEdit(dept);
        boolean visible = editable || (w != null && PUBLISHED.equals(w.getStatus()));
        Map<Long, Shift> sm = shiftMap();
        List<RosterItem> own = visible ? items.selectList(new LambdaQueryWrapper<RosterItem>().eq(RosterItem::getDeptId, dept).eq(RosterItem::getWeekStart, ws))
                : List.of();
        // 成员：本科室在职护士 + 本周有排班的人
        LinkedHashMap<Long, StaffVO> members = new LinkedHashMap<>();
        staff.listAll(null, dept, "NURSE", 1).forEach(s -> members.put(s.id(), s));
        Set<Long> home = new HashSet<>(members.keySet());
        for (RosterItem i : own) if (!members.containsKey(i.getStaffId())) { StaffVO s = staff.findVO(i.getStaffId()); if (s != null) members.put(s.id(), s); }
        Map<Long, String> levels = profiles.nurseLevels(members.keySet());
        // 成员在其他科室的排班（前后各多取一天，用于休息间隔）
        List<RosterItem> other = members.isEmpty() ? List.of() : items.selectList(new LambdaQueryWrapper<RosterItem>()
                .in(RosterItem::getStaffId, members.keySet()).ne(RosterItem::getDeptId, dept)
                .ge(RosterItem::getDutyDate, ws.minusDays(1)).le(RosterItem::getDutyDate, we.plusDays(1)));
        List<RosterItem> otherShown = visible ? other : List.of();   // 他科排班（含草稿）一并显示：冲突校验同样以它们为准
        // 前一天本科室的班（跨周的休息间隔）
        List<RosterItem> prevDay = visible ? items.selectList(new LambdaQueryWrapper<RosterItem>().eq(RosterItem::getDeptId, dept)
                .eq(RosterItem::getDutyDate, ws.minusDays(1))) : List.of();
        int maxH = params.getInt("hr.maxWeekHours", 40), minRest = params.getInt("hr.minRestHours", 8);
        Map<Long, Dept> dm = new HashMap<>();
        List<Member> rows = new ArrayList<>();
        int warnCount = 0;
        for (StaffVO s : members.values()) {
            Map<String, List<Long>> cells = new TreeMap<>();
            List<Object[]> ivs = new ArrayList<>();   // [LocalDateTime[] interval, LocalDate date]
            BigDecimal hours = BigDecimal.ZERO;
            for (RosterItem i : own) if (i.getStaffId().equals(s.id())) {
                cells.computeIfAbsent(i.getDutyDate().toString(), k -> new ArrayList<>()).add(i.getShiftId());
                Shift sh = sm.get(i.getShiftId());
                if (sh != null && work(sh)) { hours = hours.add(sh.getHours()); ivs.add(new Object[]{interval(i.getDutyDate(), sh), i.getDutyDate()}); }
            }
            for (RosterItem i : prevDay) if (i.getStaffId().equals(s.id())) {
                Shift sh = sm.get(i.getShiftId());
                if (sh != null && work(sh)) ivs.add(new Object[]{interval(i.getDutyDate(), sh), i.getDutyDate()});
            }
            List<Elsewhere> ew = new ArrayList<>();
            for (RosterItem i : otherShown) if (i.getStaffId().equals(s.id())) {
                Shift sh = sm.get(i.getShiftId());
                Dept od = dm.computeIfAbsent(i.getDeptId(), k -> { try { return depts.get(k); } catch (BizException e) { return null; } });
                if (!i.getDutyDate().isBefore(ws) && !i.getDutyDate().isAfter(we))
                    ew.add(new Elsewhere(i.getDutyDate(), i.getDeptId(), od == null ? null : od.getName(), od == null ? null : od.getNameEn(), i.getShiftId()));
                if (sh != null && work(sh)) {
                    ivs.add(new Object[]{interval(i.getDutyDate(), sh), i.getDutyDate()});
                    if (!i.getDutyDate().isBefore(ws) && !i.getDutyDate().isAfter(we)) hours = hours.add(sh.getHours());
                }
            }
            List<Warn> warns = new ArrayList<>();
            ivs.sort(Comparator.comparing(o -> ((LocalDateTime[]) o[0])[0]));
            for (int k = 1; k < ivs.size(); k++) {
                LocalDateTime prevEnd = ((LocalDateTime[]) ivs.get(k - 1)[0])[1], start = ((LocalDateTime[]) ivs.get(k)[0])[0];
                LocalDate day = (LocalDate) ivs.get(k)[1];
                long gap = ChronoUnit.MINUTES.between(prevEnd, start);
                if (gap >= 0 && gap < minRest * 60L && !day.isBefore(ws) && !day.isAfter(we)
                        && warns.stream().noneMatch(x -> "REST_SHORT".equals(x.code()) && day.equals(x.date())))
                    warns.add(new Warn("REST_SHORT", day, BigDecimal.valueOf(gap).divide(BigDecimal.valueOf(60), 1, RoundingMode.HALF_UP).toPlainString()));
            }
            if (hours.compareTo(BigDecimal.valueOf(maxH)) > 0) warns.add(new Warn("OVER_HOURS", null, hours.stripTrailingZeros().toPlainString()));
            warnCount += warns.size();
            rows.add(new Member(s.id(), s.code(), s.name(), s.nameEn(), s.titleCode(), levels.get(s.id()), home.contains(s.id()), cells,
                    hours.setScale(2, RoundingMode.HALF_UP), warns, ew));
        }
        // 人数不足
        List<Shortage> shortages = new ArrayList<>();
        if (!own.isEmpty())
            for (LocalDate day = ws; !day.isAfter(we); day = day.plusDays(1))
                for (Shift sh : sm.values()) {
                    if (!work(sh) || sh.getStatus() == null || sh.getStatus() != 1 || sh.getMinStaff() == null || sh.getMinStaff() <= 0) continue;
                    LocalDate dd = day;
                    int n = (int) own.stream().filter(i -> i.getDutyDate().equals(dd) && i.getShiftId().equals(sh.getId())).count();
                    if (n < sh.getMinStaff()) shortages.add(new Shortage(day, sh.getId(), n, sh.getMinStaff()));
                }
        shortages.sort(Comparator.comparing(Shortage::date).thenComparing(x -> sm.get(x.shiftId()).getSortNo()));
        List<LocalDate> days = new ArrayList<>();
        for (int k = 0; k < 7; k++) days.add(ws.plusDays(k));
        return new Week(dept, d.getName(), d.getNameEn(), ws, days, w == null ? "NONE" : w.getStatus(), visible, editable,
                w == null ? null : w.getPublishedAt(), w == null ? null : w.getPublishedName(), w == null ? null : w.getRemark(), shifts(), rows,
                shortages, warnCount + shortages.size(), maxH, minRest);
    }

    /** 校验某人某天在本科室的班次，不与其他科室的排班冲突；返回校验后的班次。 */
    private List<Shift> check(Long dept, Long staffId, LocalDate date, List<Long> shiftIds, Map<Long, Shift> sm) {
        List<Long> ids = shiftIds == null ? List.of() : shiftIds.stream().distinct().toList();
        if (ids.size() > 3) throw new BizException("hr.roster.tooMany");
        List<Shift> ss = new ArrayList<>();
        for (Long id : ids) {
            Shift s = sm.get(id);
            if (s == null || s.getStatus() == null || s.getStatus() != 1) throw new BizException("hr.shift.notFound");
            ss.add(s);
        }
        long nonWork = ss.stream().filter(s -> !work(s)).count();
        if (nonWork > 0 && ss.size() > 1) throw new BizException("hr.roster.mixed");
        for (int a = 0; a < ss.size(); a++)
            for (int b = a + 1; b < ss.size(); b++)
                if (overlap(interval(date, ss.get(a)), interval(date, ss.get(b)))) throw new BizException("hr.roster.overlap", ss.get(a).getName(), ss.get(b).getName());
        if (ss.isEmpty()) return ss;
        List<RosterItem> others = items.selectList(new LambdaQueryWrapper<RosterItem>().eq(RosterItem::getStaffId, staffId)
                .ge(RosterItem::getDutyDate, date.minusDays(1)).le(RosterItem::getDutyDate, date.plusDays(1)));
        for (RosterItem o : others) {
            if (o.getDeptId().equals(dept) && o.getDutyDate().equals(date)) continue;   // 将被替换
            Shift os = sm.get(o.getShiftId());
            if (os == null) continue;
            String where = deptName(o.getDeptId());
            if (o.getDutyDate().equals(date) && !o.getDeptId().equals(dept) && (!work(os) || nonWork > 0))
                throw new BizException("hr.roster.conflict", where, os.getName());
            if (work(os) && nonWork == 0)
                for (Shift s : ss)
                    if (overlap(interval(date, s), interval(o.getDutyDate(), os))) throw new BizException("hr.roster.conflict", where, os.getName());
        }
        return ss;
    }

    private String deptName(Long id) {
        try { Dept d = depts.get(id); return pick(d.getName(), d.getNameEn()); } catch (BizException e) { return String.valueOf(id); }
    }

    private void replace(Long dept, LocalDate ws, Long staffId, LocalDate date, List<Shift> ss) {
        items.delete(new LambdaQueryWrapper<RosterItem>().eq(RosterItem::getDeptId, dept).eq(RosterItem::getStaffId, staffId).eq(RosterItem::getDutyDate, date));
        for (Shift s : ss) {
            RosterItem i = new RosterItem();
            i.setDeptId(dept); i.setWeekStart(ws); i.setDutyDate(date); i.setStaffId(staffId); i.setShiftId(s.getId());
            items.insert(i);
        }
    }

    /** 设置某人某天的班次（空列表 = 清除）。 */
    @Transactional
    public Week setCell(CellForm f) {
        if (f == null || f.deptId() == null || f.staffId() == null || f.date() == null) throw new BizException("error.validation");
        requireEdit(f.deptId());
        LocalDate ws = monday(f.date());
        if (f.weekStart() != null && !monday(f.weekStart()).equals(ws)) throw new BizException("hr.roster.dateOutOfWeek");
        StaffVO s = staff.findVO(f.staffId());
        if (s == null || s.status() == null || s.status() != 1) throw new BizException("hr.staffNotFound");
        draftWeek(f.deptId(), ws);
        Map<Long, Shift> sm = shiftMap();
        List<Shift> ss = check(f.deptId(), f.staffId(), f.date(), f.shiftIds(), sm);
        replace(f.deptId(), ws, f.staffId(), f.date(), ss);
        return week(f.deptId(), ws);
    }

    /** 复制上周排班到本周（本周须为空）；与其他科室冲突的、已停用人员跳过。 */
    @Transactional
    public CopyResult copyLastWeek(Long dept, LocalDate date) {
        requireEdit(dept);
        LocalDate ws = monday(date);
        draftWeek(dept, ws);
        if (items.selectCount(new LambdaQueryWrapper<RosterItem>().eq(RosterItem::getDeptId, dept).eq(RosterItem::getWeekStart, ws)) > 0)
            throw new BizException("hr.roster.notEmpty");
        List<RosterItem> prev = items.selectList(new LambdaQueryWrapper<RosterItem>().eq(RosterItem::getDeptId, dept).eq(RosterItem::getWeekStart, ws.minusWeeks(1)));
        if (prev.isEmpty()) throw new BizException("hr.roster.prevEmpty");
        Map<Long, Shift> sm = shiftMap();
        Map<String, List<Long>> groups = new LinkedHashMap<>();
        for (RosterItem i : prev) groups.computeIfAbsent(i.getStaffId() + "|" + i.getDutyDate(), k -> new ArrayList<>()).add(i.getShiftId());
        int copied = 0, skipped = 0;
        for (var e : groups.entrySet()) {
            String[] k = e.getKey().split("\\|");
            Long sid = Long.valueOf(k[0]);
            LocalDate d = LocalDate.parse(k[1]).plusWeeks(1);
            StaffVO s = staff.findVO(sid);
            if (s == null || s.status() == null || s.status() != 1) { skipped++; continue; }
            try {
                List<Shift> ss = check(dept, sid, d, e.getValue(), sm);
                replace(dept, ws, sid, d, ss);
                copied++;
            } catch (BizException ex) { skipped++; }
        }
        return new CopyResult(week(dept, ws), copied, skipped);
    }

    @Transactional
    public Week publish(Long dept, LocalDate date) {
        requireEdit(dept);
        LocalDate ws = monday(date);
        RosterWeek w = findWeek(dept, ws);
        if (w == null || items.selectCount(new LambdaQueryWrapper<RosterItem>().eq(RosterItem::getDeptId, dept).eq(RosterItem::getWeekStart, ws)) == 0)
            throw new BizException("hr.roster.empty");
        if (PUBLISHED.equals(w.getStatus())) throw new BizException("hr.roster.published");
        w.setStatus(PUBLISHED); w.setPublishedAt(LocalDateTime.now()); w.setPublishedName(CurrentUser.get().displayName());
        if (weeks.updateById(w) == 0) throw new BizException("error.concurrentUpdate");
        return week(dept, ws);
    }

    @Transactional
    public Week unpublish(Long dept, LocalDate date, String reason) {
        requireEdit(dept);
        if (reason == null || reason.isBlank()) throw new BizException("hr.roster.reasonRequired");
        if (reason.length() > 200) throw new BizException("hr.tooLong", 200);
        LocalDate ws = monday(date);
        RosterWeek w = findWeek(dept, ws);
        if (w == null || !PUBLISHED.equals(w.getStatus())) throw new BizException("hr.roster.notPublished");
        w.setStatus(DRAFT); w.setRemark(reason.trim());
        if (weeks.updateById(w) == 0) throw new BizException("error.concurrentUpdate");
        return week(dept, ws);
    }

    /** 我的排班：已发布的周里本人的班次。 */
    public List<MyItem> my(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) throw new BizException("ops.dateOrder");
        if (ChronoUnit.DAYS.between(from, to) > 62) throw new BizException("hr.roster.rangeTooLong");
        Long sid = CurrentUser.get().staffId();
        if (sid == null) return List.of();
        List<RosterItem> mine = items.selectList(new LambdaQueryWrapper<RosterItem>().eq(RosterItem::getStaffId, sid)
                .ge(RosterItem::getDutyDate, from).le(RosterItem::getDutyDate, to).orderByAsc(RosterItem::getDutyDate));
        Map<Long, Shift> sm = shiftMap();
        Map<String, Boolean> pub = new HashMap<>();
        Map<Long, Dept> dm = new HashMap<>();
        List<MyItem> out = new ArrayList<>();
        for (RosterItem i : mine) {
            boolean p = pub.computeIfAbsent(i.getDeptId() + "|" + i.getWeekStart(), k -> {
                RosterWeek w = findWeek(i.getDeptId(), i.getWeekStart());
                return w != null && PUBLISHED.equals(w.getStatus());
            });
            if (!p || sm.get(i.getShiftId()) == null) continue;
            Dept d = dm.computeIfAbsent(i.getDeptId(), k -> { try { return depts.get(k); } catch (BizException e) { return null; } });
            out.add(new MyItem(i.getDutyDate(), i.getDeptId(), d == null ? null : d.getName(), d == null ? null : d.getNameEn(), vo(sm.get(i.getShiftId()))));
        }
        out.sort(Comparator.comparing(MyItem::date).thenComparing(x -> x.shift().startTime() == null ? "" : x.shift().startTime()));
        return out;
    }

    static String pick(String name, String nameEn) {
        boolean en = "en".equals(org.springframework.context.i18n.LocaleContextHolder.getLocale().getLanguage());
        return en && nameEn != null && !nameEn.isBlank() ? nameEn : name;
    }

    static ShiftVO vo(Shift s) {
        return new ShiftVO(s.getId(), s.getCode(), s.getAbbr(), s.getAbbrEn(), s.getName(), s.getNameEn(), s.getKind(), s.getStartTime(), s.getEndTime(),
                s.getHours(), s.getColor(), s.getMinStaff(), s.getSortNo(), s.getStatus());
    }
}
