package com.his.opd;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.system.service.ParamService;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.Staff;
import com.his.org.StaffService;
import com.his.patient.PatientDtos;
import com.his.patient.PatientService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 门诊医生站的就诊流程（OPD-05）：医生今天的出诊与患者、叫号、接诊、诊结。
 * <p>
 * 医生能看到的患者：本人出诊的号，以及本科室普通号（不指定医生）的号。普通号被某位医生接诊后，只在这位医生的列表里显示。
 * 诊断、处方等由 clinical 模块通过本服务取就诊信息，不直接读门诊表。
 */
@Service
public class DoctorVisitService {
    /** 医生列表显示的状态。要求签到时（opd.checkInRequired），未签到的"已挂号"患者不进医生列表，在分诊台"未签到"中。 */
    static final Set<String> SHOWN = Set.of(Visit.REGISTERED, Visit.WAITING, Visit.CALLED, Visit.MISSED, Visit.IN_PROGRESS, Visit.FINISHED);
    static final Set<String> SHOWN_CHECKED_IN = Set.of(Visit.WAITING, Visit.CALLED, Visit.MISSED, Visit.IN_PROGRESS, Visit.FINISHED);

    private final OpdMappers.VisitMapper visits;
    private final OpdMappers.ScheduleMapper schedules;
    private final OpdMappers.RoomMapper rooms;
    private final QueueService queue;
    private final PatientService patients;
    private final StaffService staff;
    private final DeptService depts;
    private final ParamService params;

    public DoctorVisitService(OpdMappers.VisitMapper visits, OpdMappers.ScheduleMapper schedules, OpdMappers.RoomMapper rooms,
                              QueueService queue, PatientService patients, StaffService staff, DeptService depts, ParamService params) {
        this.visits = visits; this.schedules = schedules; this.rooms = rooms; this.queue = queue;
        this.patients = patients; this.staff = staff; this.depts = depts; this.params = params;
    }

    public record DoctorSession(Long scheduleId, Long deptId, String deptName, String deptNameEn, Long doctorId, String period,
                                LocalTime startTime, LocalTime endTime, String clinicType, String status, String roomName,
                                String roomNameEn, int waiting) {}

    public record DoctorVisitRow(Long visitId, String visitNo, Integer queueNo, Long scheduleId, Long patientId, String patientNo,
                                 String patientName, String genderCode, String age, boolean allergy, String allergyStatus,
                                 String status, boolean priority, LocalTime slotStart, LocalTime slotEnd, LocalDateTime checkedInAt,
                                 LocalDateTime calledAt, LocalDateTime seenAt, LocalDateTime finishedAt, Long seenBy) {}

    public record DoctorBoard(Long staffId, Long deptId, List<DoctorSession> sessions, List<DoctorVisitRow> visits) {}

    /** 就诊信息（供 clinical 模块使用）。doctorId 为出诊医生（普通号为空），seenBy 为实际接诊医生。 */
    public record VisitContext(Long id, String visitNo, Long patientId, Long deptId, String deptName, String deptNameEn,
                               Long scheduleId, Long doctorId, LocalDate visitDate, String clinicType, String status,
                               Long seenBy, LocalDateTime seenAt, LocalDateTime finishedAt, String settleType, Integer queueNo) {}

    public record HistoryRow(Long visitId, String visitNo, LocalDate visitDate, Long deptId, String deptName, String deptNameEn,
                             Long doctorId, String doctorName, String doctorNameEn, String status) {}

    // ------------------------------------------------------------------ 列表

    public DoctorBoard board(LocalDate date) {
        Staff me = me();
        LocalDate d = date == null ? LocalDate.now() : date;
        List<Schedule> list = schedules.selectList(new LambdaQueryWrapper<Schedule>().eq(Schedule::getWorkDate, d)
                .and(w -> w.eq(Schedule::getDoctorId, me.getId())
                        .or(x -> x.isNull(Schedule::getDoctorId).eq(Schedule::getDeptId, me.getDeptId())))
                .orderByAsc(Schedule::getStartTime));
        if (list.isEmpty()) return new DoctorBoard(me.getId(), me.getDeptId(), List.of(), List.of());
        Map<Long, Schedule> byId = list.stream().collect(Collectors.toMap(Schedule::getId, s -> s));
        List<Visit> vs = new ArrayList<>(visits.selectList(new LambdaQueryWrapper<Visit>()
                        .in(Visit::getScheduleId, byId.keySet())
                        .in(Visit::getStatus, params.getBool("opd.checkInRequired", true) ? SHOWN_CHECKED_IN : SHOWN))
                .stream()
                // 普通号：别的医生已接诊的不显示
                .filter(v -> byId.get(v.getScheduleId()).getDoctorId() != null || v.getSeenBy() == null || v.getSeenBy().equals(me.getId()))
                .toList());
        vs.sort(QueueService.QUEUE_ORDER);
        Map<Long, Room> roomMap = new HashMap<>();
        list.stream().map(Schedule::getRoomId).filter(Objects::nonNull).distinct()
                .forEach(id -> Optional.ofNullable(rooms.selectById(id)).ifPresent(r -> roomMap.put(id, r)));
        List<DoctorSession> sessions = list.stream().map(s -> {
            Dept dept = depts.get(s.getDeptId());
            Room r = roomMap.get(s.getRoomId());
            int waiting = (int) vs.stream().filter(v -> v.getScheduleId().equals(s.getId()) && Visit.WAITING.equals(v.getStatus())).count();
            return new DoctorSession(s.getId(), s.getDeptId(), dept.getName(), dept.getNameEn(), s.getDoctorId(), s.getPeriod(),
                    s.getStartTime(), s.getEndTime(), s.getClinicType(), s.getStatus(), r == null ? null : r.getName(),
                    r == null ? null : r.getNameEn(), waiting);
        }).toList();
        return new DoctorBoard(me.getId(), me.getDeptId(), sessions, vs.stream().map(this::row).toList());
    }

    private DoctorVisitRow row(Visit v) {
        PatientDtos.PatientVO p = patients.toVO(patients.get(v.getPatientId()));
        return new DoctorVisitRow(v.getId(), v.getVisitNo(), v.getQueueNo(), v.getScheduleId(), v.getPatientId(), p.patientNo(), p.name(),
                p.genderCode(), p.age(), p.allergy(), p.allergyStatus(), v.getStatus(), Integer.valueOf(1).equals(v.getPriority()),
                v.getSlotStart(), v.getSlotEnd(), v.getCheckedInAt(), v.getCalledAt(), v.getSeenAt(), v.getFinishedAt(), v.getSeenBy());
    }

    // ------------------------------------------------------------------ 叫号（复用分诊队列）

    public QueueService.QueueRow callNext(Long scheduleId) {
        Schedule s = schedules.selectById(scheduleId);
        if (s == null) throw BizException.notFound("schedule");
        checkSchedule(s, me());
        return queue.callNext(scheduleId);
    }

    public QueueService.QueueRow call(Long visitId) {
        mine(visitId);
        return queue.call(visitId);
    }

    public QueueService.QueueRow recall(Long visitId) {
        mine(visitId);
        return queue.recall(visitId);
    }

    // ------------------------------------------------------------------ 接诊 / 诊结

    /** 接诊：未诊的患者（未签到的也可以，患者直接进诊室的情况）进入"就诊中"；已诊的可以重新接诊（补开、修改）。 */
    @Transactional
    public VisitContext receive(Long visitId) {
        Visit v = mine(visitId);
        Staff me = me();
        if (!v.getVisitDate().equals(LocalDate.now())) throw new BizException("opd.notToday", v.getVisitDate());
        if (Visit.IN_PROGRESS.equals(v.getStatus()) && me.getId().equals(v.getSeenBy())) return context(v);
        if (!RegistrationService.NOT_SEEN.contains(v.getStatus()) && !Visit.FINISHED.equals(v.getStatus()))
            throw new BizException("opd.cannotReceive");
        v.setStatus(Visit.IN_PROGRESS);
        if (v.getSeenAt() == null) v.setSeenAt(LocalDateTime.now());
        v.setSeenBy(me.getId());
        v.setFinishedAt(null);
        v.setFinishedBy(null);
        save(v);
        return context(v);
    }

    /** 诊结。诊断等前置检查由调用方（clinical 模块）完成。 */
    @Transactional
    public VisitContext finish(Long visitId) {
        Visit v = mine(visitId);
        if (!Visit.IN_PROGRESS.equals(v.getStatus())) throw new BizException("opd.notInProgress");
        v.setStatus(Visit.FINISHED);
        v.setFinishedAt(LocalDateTime.now());
        v.setFinishedBy(me().getId());
        save(v);
        return context(v);
    }

    // ------------------------------------------------------------------ 查询（clinical 模块使用）

    public VisitContext context(Long visitId) {
        return context(visit(visitId));
    }

    /** 当前医生可以诊治这次就诊（就诊中，且是本人接诊）。开处方、写诊断前调用。 */
    public VisitContext requireInProgress(Long visitId) {
        Visit v = mine(visitId);
        if (!Visit.IN_PROGRESS.equals(v.getStatus())) throw new BizException("opd.notInProgress");
        if (!me().getId().equals(v.getSeenBy())) throw new BizException(HttpStatus.FORBIDDEN, "opd.seenByOther");
        return context(v);
    }

    /** 当前医生可以查看这次就诊。 */
    public VisitContext requireViewable(Long visitId) {
        return context(mine(visitId));
    }

    /** 患者的历次门诊就诊（已接诊的），最近的在前。 */
    public List<HistoryRow> history(Long patientId, int limit) {
        return visits.selectList(new LambdaQueryWrapper<Visit>().eq(Visit::getPatientId, patientId)
                        .in(Visit::getStatus, Visit.IN_PROGRESS, Visit.FINISHED)
                        .orderByDesc(Visit::getVisitDate).orderByDesc(Visit::getSeenAt).last("LIMIT " + Math.min(Math.max(limit, 1), 100)))
                .stream().map(v -> {
                    Dept d = depts.get(v.getDeptId());
                    Long docId = v.getSeenBy() != null ? v.getSeenBy() : v.getDoctorId();
                    Staff doc = docId == null ? null : staff.get(docId);
                    return new HistoryRow(v.getId(), v.getVisitNo(), v.getVisitDate(), d.getId(), d.getName(), d.getNameEn(), docId,
                            doc == null ? null : doc.getName(), doc == null ? null : doc.getNameEn(), v.getStatus());
                }).toList();
    }

    // ------------------------------------------------------------------ 内部

    private VisitContext context(Visit v) {
        Dept d = depts.get(v.getDeptId());
        return new VisitContext(v.getId(), v.getVisitNo(), v.getPatientId(), v.getDeptId(), d.getName(), d.getNameEn(), v.getScheduleId(),
                v.getDoctorId(), v.getVisitDate(), v.getClinicType(), v.getStatus(), v.getSeenBy(), v.getSeenAt(), v.getFinishedAt(),
                v.getSettleType(), v.getQueueNo());
    }

    private Visit visit(Long id) {
        Visit v = visits.selectById(id);
        if (v == null) throw BizException.notFound("visit");
        return v;
    }

    /** 本人的号、本科室普通号，或本人接诊过的就诊。 */
    private Visit mine(Long visitId) {
        Visit v = visit(visitId);
        Staff me = me();
        if (me.getId().equals(v.getSeenBy())) return v;
        checkSchedule(schedules.selectById(v.getScheduleId()), me);
        return v;
    }

    private static void checkSchedule(Schedule s, Staff me) {
        boolean ok = me.getId().equals(s.getDoctorId()) || (s.getDoctorId() == null && s.getDeptId().equals(me.getDeptId()));
        if (!ok) throw new BizException(HttpStatus.FORBIDDEN, "opd.notYourPatient");
    }

    private Staff me() {
        SessionUser u = CurrentUser.get();
        if (u.staffId() == null) throw new BizException(HttpStatus.FORBIDDEN, "opd.notDoctor");
        return staff.get(u.staffId());
    }

    private void save(Visit v) {
        if (visits.updateById(v) != 1) throw new BizException("error.concurrentUpdate");
    }
}
