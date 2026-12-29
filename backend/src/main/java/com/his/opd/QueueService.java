package com.his.opd;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.Staff;
import com.his.org.StaffService;
import com.his.patient.PatientDtos;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 分诊叫号（OPD-04）：签到 → 候诊 → 叫号 / 复呼 / 过号；诊室维护；叫号屏数据。
 * <p>
 * 候诊顺序按 sort_key、签到时间：按时签到 = 序号×1000；过号或迟到重新签到排在第 N 位候诊患者之后（opd.missedRejoinAfter）；
 * 护士标记优先的排到最前。叫号屏只读 opd_call 与脱敏后的姓名。
 * <p>
 * 数据范围：用户设置了科室数据范围的，只能操作这些科室的队列；未设置的不限。
 */
@Service
public class QueueService {
    /** 在队列中显示的状态（已挂号未签到也显示，便于护士看到"未到"）。 */
    static final Set<String> IN_QUEUE = Set.of(Visit.REGISTERED, Visit.WAITING, Visit.CALLED, Visit.MISSED, Visit.IN_PROGRESS);

    private final OpdMappers.VisitMapper visits;
    private final OpdMappers.ScheduleMapper schedules;
    private final OpdMappers.RoomMapper rooms;
    private final OpdMappers.CallMapper calls;
    private final PatientService patients;
    private final StaffService staff;
    private final DeptService depts;
    private final ParamService params;

    public QueueService(OpdMappers.VisitMapper visits, OpdMappers.ScheduleMapper schedules, OpdMappers.RoomMapper rooms,
                        OpdMappers.CallMapper calls, PatientService patients, StaffService staff, DeptService depts, ParamService params) {
        this.visits = visits; this.schedules = schedules; this.rooms = rooms; this.calls = calls;
        this.patients = patients; this.staff = staff; this.depts = depts; this.params = params;
    }

    // ------------------------------------------------------------------ 数据结构

    public record QueueRow(Long visitId, String visitNo, Integer queueNo, Long patientId, String patientNo, String patientName,
                           String genderCode, String age, boolean allergy, LocalTime slotStart, LocalTime slotEnd, String status,
                           boolean priority, boolean booked, LocalDateTime checkedInAt, LocalDateTime calledAt, int callCount,
                           LocalDateTime missedAt, boolean late) {}

    public record QueueBoard(Long scheduleId, Long deptId, String deptName, String deptNameEn, Long doctorId, String doctorName,
                             String doctorNameEn, String titleCode, String period, LocalTime startTime, LocalTime endTime,
                             String clinicType, String status, Long roomId, String roomName, String roomNameEn,
                             int registered, int waiting, int called, int missed, int inProgress, List<QueueRow> rows) {}

    public record RoomForm(Long deptId, String code, String name, String nameEn, String location, Integer sortNo) {}

    public record ScreenCall(Long id, Integer queueNo, String nameMasked, String roomName, String roomNameEn, String deptName,
                             String deptNameEn, String kind, LocalDateTime calledAt) {}

    public record ScreenItem(Integer queueNo, String nameMasked) {}

    public record ScreenBoard(Long scheduleId, String deptName, String deptNameEn, String doctorName, String doctorNameEn,
                              String roomName, String roomNameEn, ScreenItem current, List<ScreenItem> next, int waiting) {}

    public record Screen(LocalDateTime now, List<ScreenCall> calls, List<ScreenBoard> boards) {}

    // ------------------------------------------------------------------ 队列

    /** 某天（默认今天）某科室各出诊的候诊队列。 */
    public List<QueueBoard> boards(LocalDate date, Long deptId) {
        LocalDate d = date == null ? LocalDate.now() : date;
        if (deptId != null) checkScope(deptId);
        Set<Long> scope = scope();
        List<Schedule> list = schedules.selectList(new LambdaQueryWrapper<Schedule>().eq(Schedule::getWorkDate, d)
                .eq(deptId != null, Schedule::getDeptId, deptId)
                .in(deptId == null && !scope.isEmpty(), Schedule::getDeptId, scope)
                .orderByAsc(Schedule::getDeptId).orderByAsc(Schedule::getStartTime));
        if (list.isEmpty()) return List.of();
        Map<Long, List<Visit>> bySchedule = visits.selectList(new LambdaQueryWrapper<Visit>()
                        .in(Visit::getScheduleId, list.stream().map(Schedule::getId).toList()).in(Visit::getStatus, IN_QUEUE))
                .stream().collect(Collectors.groupingBy(Visit::getScheduleId));
        Map<Long, Room> roomMap = roomMap(list.stream().map(Schedule::getRoomId).toList());
        LocalTime now = LocalTime.now();
        boolean today = d.equals(LocalDate.now());
        return list.stream().map(s -> {
            List<Visit> vs = new ArrayList<>(bySchedule.getOrDefault(s.getId(), List.of()));
            vs.sort(QUEUE_ORDER);
            List<QueueRow> rows = vs.stream().map(v -> row(v, today && Visit.REGISTERED.equals(v.getStatus()) && v.getSlotEnd().isBefore(now))).toList();
            Staff doc = s.getDoctorId() == null ? null : staff.get(s.getDoctorId());
            Dept dept = depts.get(s.getDeptId());
            Room room = roomMap.get(s.getRoomId());
            return new QueueBoard(s.getId(), s.getDeptId(), dept.getName(), dept.getNameEn(), s.getDoctorId(),
                    doc == null ? null : doc.getName(), doc == null ? null : doc.getNameEn(), doc == null ? null : doc.getTitleCode(),
                    s.getPeriod(), s.getStartTime(), s.getEndTime(), s.getClinicType(), s.getStatus(), s.getRoomId(),
                    room == null ? null : room.getName(), room == null ? null : room.getNameEn(),
                    count(vs, Visit.REGISTERED), count(vs, Visit.WAITING), count(vs, Visit.CALLED), count(vs, Visit.MISSED),
                    count(vs, Visit.IN_PROGRESS), rows);
        }).toList();
    }

    /** 就诊中、已叫号的在前（最近叫的最前），然后候诊（按排序值、签到时间），再未签到（按序号），最后过号。 */
    static final Comparator<Visit> QUEUE_ORDER = Comparator
            .comparingInt((Visit v) -> switch (v.getStatus()) {
                case Visit.IN_PROGRESS -> 0;
                case Visit.CALLED -> 1;
                case Visit.WAITING -> 2;
                case Visit.REGISTERED -> 3;
                default -> 4;
            })
            .thenComparing((Visit v) -> Visit.CALLED.equals(v.getStatus()) ? -epoch(v.getCalledAt()) : 0L)
            .thenComparing(v -> v.getSortKey() == null ? Long.MAX_VALUE : v.getSortKey())
            .thenComparing(v -> v.getCheckedInAt() == null ? LocalDateTime.MAX : v.getCheckedInAt())
            .thenComparing(v -> v.getQueueNo() == null ? Integer.MAX_VALUE : v.getQueueNo());

    private static long epoch(LocalDateTime t) { return t == null ? 0 : t.toEpochSecond(java.time.ZoneOffset.UTC); }

    private static int count(List<Visit> vs, String status) { return (int) vs.stream().filter(v -> status.equals(v.getStatus())).count(); }

    private QueueRow row(Visit v, boolean late) {
        PatientDtos.PatientVO p = patients.toVO(patients.get(v.getPatientId()));
        return new QueueRow(v.getId(), v.getVisitNo(), v.getQueueNo(), v.getPatientId(), p.patientNo(), p.name(), p.genderCode(), p.age(),
                p.allergy(), v.getSlotStart(), v.getSlotEnd(), v.getStatus(), Integer.valueOf(1).equals(v.getPriority()),
                Integer.valueOf(1).equals(v.getBooked()), v.getCheckedInAt(), v.getCalledAt(),
                v.getCallCount() == null ? 0 : v.getCallCount(), v.getMissedAt(), late);
    }

    // ------------------------------------------------------------------ 签到

    /** 签到：扫挂号单条码（就诊号）或在列表中点签到。过号的患者再次签到按重排规则排队。 */
    @Transactional
    public QueueRow checkIn(String code) {
        if (code == null || code.isBlank()) throw new BizException("error.validation", "code");
        String c = code.trim().toUpperCase();
        Visit v = c.startsWith("MZ")
                ? visits.selectOne(new LambdaQueryWrapper<Visit>().eq(Visit::getVisitNo, c))
                : c.matches("\\d{1,19}") ? visits.selectById(Long.valueOf(c)) : null;
        if (v == null) throw new BizException("opd.visitNotFound", code.trim());
        checkScope(v.getDeptId());
        if (!v.getVisitDate().equals(LocalDate.now())) throw new BizException("opd.notToday", v.getVisitDate());
        switch (v.getStatus()) {
            case Visit.BOOKED, Visit.PAYING -> throw new BizException("opd.notPaidYet");
            case Visit.WAITING, Visit.CALLED -> throw new BizException("opd.alreadyCheckedIn", v.getQueueNo());
            case Visit.REGISTERED, Visit.MISSED -> { }
            default -> throw new BizException("opd.cannotCheckIn");
        }
        boolean late = Visit.MISSED.equals(v.getStatus()) || v.getSlotEnd().isBefore(LocalTime.now());
        List<Long> keys = waitingKeys(v.getScheduleId());
        v.setSortKey(late ? QueueRules.rejoinKey(keys, params.getInt("opd.missedRejoinAfter", 3), v.getQueueNo())
                : QueueRules.onTimeKey(v.getQueueNo()));
        v.setStatus(Visit.WAITING);
        v.setCheckedInAt(LocalDateTime.now());
        v.setCheckedInBy(CurrentUser.idOrNull());
        save(v);
        return row(v, false);
    }

    /** 自动签到（不要求签到时，缴费成功即进入候诊）。在收费事务内调用。 */
    static void autoCheckIn(Visit v) {
        v.setStatus(Visit.WAITING);
        v.setCheckedInAt(LocalDateTime.now());
        v.setSortKey(QueueRules.onTimeKey(v.getQueueNo()));
    }

    @Transactional
    public QueueRow undoCheckIn(Long visitId) {
        Visit v = queueVisit(visitId);
        if (!Visit.WAITING.equals(v.getStatus())) throw new BizException("opd.notWaiting");
        v.setStatus(Visit.REGISTERED);
        v.setCheckedInAt(null);
        v.setCheckedInBy(null);
        v.setSortKey(null);
        v.setPriority(0);
        save(v);
        return row(v, false);
    }

    @Transactional
    public QueueRow prioritize(Long visitId) {
        Visit v = queueVisit(visitId);
        if (!Visit.WAITING.equals(v.getStatus())) throw new BizException("opd.notWaiting");
        v.setSortKey(QueueRules.priorityKey(waitingKeys(v.getScheduleId()), v.getQueueNo()));
        v.setPriority(1);
        save(v);
        return row(v, false);
    }

    // ------------------------------------------------------------------ 叫号

    /** 叫某位候诊患者（也可直接叫过号的患者）。 */
    @Transactional
    public QueueRow call(Long visitId) {
        Visit v = queueVisit(visitId);
        if (!Visit.WAITING.equals(v.getStatus()) && !Visit.MISSED.equals(v.getStatus())) throw new BizException("opd.notWaiting");
        return doCall(v, Call.CALL);
    }

    /** 下一位：本出诊候诊队列中排第一的患者。 */
    @Transactional
    public QueueRow callNext(Long scheduleId) {
        Schedule s = schedule(scheduleId);
        checkScope(s.getDeptId());
        Visit v = visits.selectList(new LambdaQueryWrapper<Visit>().eq(Visit::getScheduleId, scheduleId).eq(Visit::getStatus, Visit.WAITING))
                .stream().min(QUEUE_ORDER).orElseThrow(() -> new BizException("opd.queueEmpty"));
        return doCall(v, Call.CALL);
    }

    /** 复呼：再叫一次已叫号的患者。 */
    @Transactional
    public QueueRow recall(Long visitId) {
        Visit v = queueVisit(visitId);
        if (!Visit.CALLED.equals(v.getStatus())) throw new BizException("opd.notCalled");
        return doCall(v, Call.RECALL);
    }

    /** 过号：叫号后未到。患者回来后重新签到，排在第 N 位之后。 */
    @Transactional
    public QueueRow miss(Long visitId) {
        Visit v = queueVisit(visitId);
        if (!Visit.CALLED.equals(v.getStatus()) && !Visit.WAITING.equals(v.getStatus())) throw new BizException("opd.notCalled");
        v.setStatus(Visit.MISSED);
        v.setMissedAt(LocalDateTime.now());
        v.setPriority(0);
        save(v);
        return row(v, false);
    }

    private QueueRow doCall(Visit v, String kind) {
        Schedule s = schedule(v.getScheduleId());
        if (!Schedule.OPEN.equals(s.getStatus())) throw new BizException("opd.scheduleStopped");
        if (s.getRoomId() == null) throw new BizException("opd.roomRequired");
        Room room = rooms.selectById(s.getRoomId());
        LocalDateTime now = LocalDateTime.now();
        v.setStatus(Visit.CALLED);
        v.setCalledAt(now);
        v.setCallCount((v.getCallCount() == null ? 0 : v.getCallCount()) + 1);
        save(v);
        Call c = new Call();
        c.setVisitId(v.getId());
        c.setScheduleId(s.getId());
        c.setDeptId(s.getDeptId());
        c.setRoomId(s.getRoomId());
        c.setRoomName(room == null ? null : room.getName());
        c.setRoomNameEn(room == null ? null : room.getNameEn());
        c.setQueueNo(v.getQueueNo());
        c.setNameMasked(QueueRules.maskName(patients.get(v.getPatientId()).getName()));
        c.setKind(kind);
        c.setCalledAt(now);
        c.setCalledBy(CurrentUser.idOrNull());
        calls.insert(c);
        return row(v, false);
    }

    // ------------------------------------------------------------------ 诊室

    public List<Room> rooms(Long deptId, boolean activeOnly) {
        return rooms.selectList(new LambdaQueryWrapper<Room>().eq(deptId != null, Room::getDeptId, deptId)
                .eq(activeOnly, Room::getStatus, 1).orderByAsc(Room::getDeptId).orderByAsc(Room::getSortNo).orderByAsc(Room::getCode));
    }

    @Transactional
    public Room saveRoom(Long id, RoomForm f) {
        if (f.deptId() == null || blank(f.code()) || blank(f.name())) throw new BizException("error.validation", "room");
        depts.get(f.deptId());
        if (rooms.exists(new LambdaQueryWrapper<Room>().eq(Room::getCode, f.code().trim()).ne(id != null, Room::getId, id)))
            throw new BizException("error.duplicate");
        Room r = id == null ? new Room() : room(id);
        r.setDeptId(f.deptId());
        r.setCode(f.code().trim());
        r.setName(f.name().trim());
        r.setNameEn(blank(f.nameEn()) ? null : f.nameEn().trim());
        r.setLocation(blank(f.location()) ? null : f.location().trim());
        r.setSortNo(f.sortNo() == null ? 0 : f.sortNo());
        if (id == null) { r.setStatus(1); rooms.insert(r); } else rooms.updateById(r);
        return r;
    }

    @Transactional
    public void setRoomStatus(Long id, int status) {
        Room r = room(id);
        r.setStatus(status == 1 ? 1 : 0);
        rooms.updateById(r);
    }

    /** 给某次出诊指定诊室（分诊护士或门诊办公室）。 */
    @Transactional
    public void assignRoom(Long scheduleId, Long roomId) {
        Schedule s = schedule(scheduleId);
        checkScope(s.getDeptId());
        if (roomId != null && !Integer.valueOf(1).equals(room(roomId).getStatus())) throw new BizException("opd.roomDisabled");
        s.setRoomId(roomId);
        schedules.updateById(s);
    }

    private Room room(Long id) {
        Room r = rooms.selectById(id);
        if (r == null) throw BizException.notFound("room");
        return r;
    }

    private Map<Long, Room> roomMap(Collection<Long> ids) {
        Set<Long> set = ids.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (set.isEmpty()) return Map.of();
        return rooms.selectBatchIds(set).stream().collect(Collectors.toMap(Room::getId, r -> r));
    }

    // ------------------------------------------------------------------ 叫号屏

    /** 叫号屏：所选科室今天的最近叫号与各诊室当前 / 后续患者（姓名脱敏）。 */
    public Screen screen(List<Long> deptIds) {
        if (deptIds == null || deptIds.isEmpty()) throw new BizException("error.validation", "deptIds");
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        Map<Long, Dept> deptMap = new HashMap<>();
        deptIds.forEach(id -> deptMap.put(id, depts.get(id)));
        List<ScreenCall> recent = calls.selectList(new LambdaQueryWrapper<Call>().in(Call::getDeptId, deptIds)
                        .ge(Call::getCalledAt, today.atStartOfDay()).orderByDesc(Call::getCalledAt).last("LIMIT 12"))
                .stream().map(c -> {
                    Dept d = deptMap.get(c.getDeptId());
                    return new ScreenCall(c.getId(), c.getQueueNo(), c.getNameMasked(), c.getRoomName(), c.getRoomNameEn(),
                            d.getName(), d.getNameEn(), c.getKind(), c.getCalledAt());
                }).toList();
        // 正在出诊（开始前 30 分钟到结束后 60 分钟）或还有人排队的出诊
        LocalTime t = now.toLocalTime();
        List<Schedule> list = schedules.selectList(new LambdaQueryWrapper<Schedule>().eq(Schedule::getWorkDate, today)
                .in(Schedule::getDeptId, deptIds).eq(Schedule::getStatus, Schedule.OPEN).orderByAsc(Schedule::getStartTime));
        Map<Long, List<Visit>> bySchedule = list.isEmpty() ? Map.of() : visits.selectList(new LambdaQueryWrapper<Visit>()
                        .in(Visit::getScheduleId, list.stream().map(Schedule::getId).toList())
                        .in(Visit::getStatus, Visit.WAITING, Visit.CALLED, Visit.IN_PROGRESS))
                .stream().collect(Collectors.groupingBy(Visit::getScheduleId));
        Map<Long, Room> roomMap = roomMap(list.stream().map(Schedule::getRoomId).toList());
        List<ScreenBoard> boards = new ArrayList<>();
        for (Schedule s : list) {
            List<Visit> vs = new ArrayList<>(bySchedule.getOrDefault(s.getId(), List.of()));
            boolean active = !t.isBefore(s.getStartTime().minusMinutes(30)) && !t.isAfter(s.getEndTime().plusMinutes(60));
            if (!active && vs.isEmpty()) continue;
            vs.sort(QUEUE_ORDER);
            // 当前号：最近一次叫到的患者（医生接诊后仍显示，直到叫下一位）
            Visit cur = vs.stream().filter(v -> v.getCalledAt() != null && !Visit.WAITING.equals(v.getStatus()))
                    .max(Comparator.comparing(Visit::getCalledAt)).orElse(null);
            List<Visit> waiting = vs.stream().filter(v -> Visit.WAITING.equals(v.getStatus())).toList();
            Staff doc = s.getDoctorId() == null ? null : staff.get(s.getDoctorId());
            Dept d = deptMap.get(s.getDeptId());
            Room room = roomMap.get(s.getRoomId());
            boards.add(new ScreenBoard(s.getId(), d.getName(), d.getNameEn(), doc == null ? null : doc.getName(), doc == null ? null : doc.getNameEn(),
                    room == null ? null : room.getName(), room == null ? null : room.getNameEn(), cur == null ? null : screenItem(cur),
                    waiting.stream().limit(5).map(this::screenItem).toList(), waiting.size()));
        }
        return new Screen(now, recent, boards);
    }

    private ScreenItem screenItem(Visit v) {
        return new ScreenItem(v.getQueueNo(), QueueRules.maskName(patients.get(v.getPatientId()).getName()));
    }

    // ------------------------------------------------------------------ 内部

    private List<Long> waitingKeys(Long scheduleId) {
        return visits.selectList(new LambdaQueryWrapper<Visit>().eq(Visit::getScheduleId, scheduleId).eq(Visit::getStatus, Visit.WAITING))
                .stream().map(Visit::getSortKey).filter(Objects::nonNull).sorted().toList();
    }

    private Visit queueVisit(Long id) {
        Visit v = visits.selectById(id);
        if (v == null) throw BizException.notFound("visit");
        checkScope(v.getDeptId());
        if (!v.getVisitDate().equals(LocalDate.now())) throw new BizException("opd.notToday", v.getVisitDate());
        return v;
    }

    private Schedule schedule(Long id) {
        Schedule s = schedules.selectById(id);
        if (s == null) throw BizException.notFound("schedule");
        return s;
    }

    private void save(Visit v) {
        if (visits.updateById(v) != 1) throw new BizException("error.concurrentUpdate");
    }

    private static Set<Long> scope() {
        SessionUser u = CurrentUser.getOrNull();
        return u == null || u.scopeDeptIds() == null ? Set.of() : u.scopeDeptIds();
    }

    /** 设置了科室数据范围的用户只能操作范围内科室。 */
    static void checkScope(Long deptId) {
        Set<Long> s = scope();
        if (!s.isEmpty() && !s.contains(deptId)) throw new BizException(HttpStatus.FORBIDDEN, "opd.outOfScope");
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
