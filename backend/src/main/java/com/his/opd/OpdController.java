package com.his.opd;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.opd.RegistrationService.*;
import com.his.opd.ScheduleService.*;
import com.his.opd.QueueService.*;
import com.his.system.service.ParamService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/opd")
public class OpdController {
    private final ScheduleService schedules;
    private final RegistrationService reg;
    private final QueueService queue;
    private final ParamService params;

    public OpdController(ScheduleService schedules, RegistrationService reg, QueueService queue, ParamService params) {
        this.schedules = schedules; this.reg = reg; this.queue = queue; this.params = params;
    }

    public record OpdSettings(int bookDays, int payExpireMinutes, boolean cancelSameDayOnly, boolean checkInRequired) {}

    /** 前端需要的门诊参数（参数页需要系统管理权限，这里只读几个公开值）。 */
    @GetMapping("/settings")
    @PreAuthorize("hasAnyAuthority('opd:register','opd:appoint','opd:visit','opd:schedule')")
    public ApiResult<OpdSettings> settings() {
        return ApiResult.ok(new OpdSettings(params.getInt("opd.bookDays", 7), params.getInt("bil.payExpireMinutes", 5),
                params.getBool("opd.cancelSameDayOnly", true), params.getBool("opd.checkInRequired", true)));
    }

    // ------------------------------------------------------------------ 排班

    @GetMapping("/schedules")
    @PreAuthorize("hasAuthority('opd:schedule')")
    public ApiResult<List<ScheduleVO>> schedules(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                 @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                 @RequestParam(required = false) Long deptId, @RequestParam(required = false) Long doctorId) {
        return ApiResult.ok(schedules.list(from, to, deptId, doctorId));
    }

    /** 挂号 / 预约选号用：某天出诊中且有剩余时段的排班。 */
    @GetMapping("/schedules/available")
    @PreAuthorize("hasAnyAuthority('opd:register','opd:appoint')")
    public ApiResult<List<ScheduleVO>> available(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                                 @RequestParam(required = false) Long deptId) {
        return ApiResult.ok(schedules.available(date, deptId));
    }

    @GetMapping("/schedules/defaults")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    public ApiResult<Defaults> defaults(@RequestParam Long deptId, @RequestParam(required = false) Long doctorId) {
        return ApiResult.ok(schedules.defaults(deptId, doctorId));
    }

    @PostMapping("/schedules")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "CREATE", module = "OPD", targetType = "SCHEDULE")
    public ApiResult<ScheduleVO> create(@RequestBody ScheduleForm f) { return ApiResult.ok(schedules.create(f)); }

    @PutMapping("/schedules/{id}")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "UPDATE", module = "OPD", targetType = "SCHEDULE")
    public ApiResult<ScheduleVO> update(@PathVariable Long id, @RequestBody ScheduleForm f) { return ApiResult.ok(schedules.update(id, f)); }

    @DeleteMapping("/schedules/{id}")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "DELETE", module = "OPD", targetType = "SCHEDULE")
    public ApiResult<Void> delete(@PathVariable Long id) { schedules.delete(id); return ApiResult.ok(); }

    /** 停诊，返回需要通知的已预约 / 已挂号患者。 */
    @PostMapping("/schedules/{id}/stop")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "STOP", module = "OPD", targetType = "SCHEDULE")
    public ApiResult<List<VisitVO>> stop(@PathVariable Long id, @RequestBody ReasonForm f) {
        schedules.stop(id, f.reason());
        return ApiResult.ok(reg.activeOfSchedule(id));
    }

    @PostMapping("/schedules/{id}/resume")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "RESUME", module = "OPD", targetType = "SCHEDULE")
    public ApiResult<ScheduleVO> resume(@PathVariable Long id) { return ApiResult.ok(schedules.resume(id)); }

    @GetMapping("/schedules/{id}/visits")
    @PreAuthorize("hasAuthority('opd:schedule')")
    public ApiResult<List<VisitVO>> scheduleVisits(@PathVariable Long id) { return ApiResult.ok(reg.activeOfSchedule(id)); }

    public record GenerateForm(LocalDate from, LocalDate to, Long deptId) {}

    @PostMapping("/schedules/generate")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "GENERATE", module = "OPD", targetType = "SCHEDULE")
    public ApiResult<GenerateResult> generate(@RequestBody GenerateForm f) { return ApiResult.ok(schedules.generate(f.from(), f.to(), f.deptId())); }

    @GetMapping("/templates")
    @PreAuthorize("hasAuthority('opd:schedule')")
    public ApiResult<List<TemplateVO>> templates(@RequestParam(required = false) Long deptId) { return ApiResult.ok(schedules.templates(deptId)); }

    @PostMapping("/templates")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "CREATE", module = "OPD", targetType = "SCHEDULE_TEMPLATE")
    public ApiResult<Void> createTemplate(@RequestBody ScheduleForm f) { schedules.saveTemplate(null, f); return ApiResult.ok(); }

    @PutMapping("/templates/{id}")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "UPDATE", module = "OPD", targetType = "SCHEDULE_TEMPLATE")
    public ApiResult<Void> updateTemplate(@PathVariable Long id, @RequestBody ScheduleForm f) { schedules.saveTemplate(id, f); return ApiResult.ok(); }

    @PutMapping("/templates/{id}/status/{status}")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "UPDATE", module = "OPD", targetType = "SCHEDULE_TEMPLATE")
    public ApiResult<Void> templateStatus(@PathVariable Long id, @PathVariable int status) { schedules.setTemplateStatus(id, status); return ApiResult.ok(); }

    @DeleteMapping("/templates/{id}")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "DELETE", module = "OPD", targetType = "SCHEDULE_TEMPLATE")
    public ApiResult<Void> deleteTemplate(@PathVariable Long id) { schedules.deleteTemplate(id); return ApiResult.ok(); }

    // ------------------------------------------------------------------ 预约与挂号

    @PostMapping("/insurance/person")
    @PreAuthorize("hasAuthority('opd:register')")
    @Audited(action = "QUERY", module = "OPD", targetType = "INSURANCE_PERSON")
    public ApiResult<InsPersonVO> insPerson(@RequestBody InsPersonForm f) { return ApiResult.ok(reg.insPerson(f)); }

    @PostMapping("/visits/book")
    @PreAuthorize("hasAuthority('opd:appoint')")
    @Audited(action = "BOOK", module = "OPD", targetType = "VISIT")
    public ApiResult<VisitVO> book(@RequestBody BookForm f) { return ApiResult.ok(reg.book(f)); }

    @PostMapping("/visits/register")
    @PreAuthorize("hasAuthority('opd:register')")
    @Audited(action = "REGISTER", module = "OPD", targetType = "VISIT")
    public ApiResult<RegResult> register(@RequestBody RegisterForm f) { return ApiResult.ok(reg.register(f)); }

    @PostMapping("/visits/{id}/check-in")
    @PreAuthorize("hasAuthority('opd:register')")
    @Audited(action = "CHECK_IN", module = "OPD", targetType = "VISIT")
    public ApiResult<RegResult> checkIn(@PathVariable Long id, @RequestBody(required = false) CheckInForm f) { return ApiResult.ok(reg.checkIn(id, f)); }

    @PostMapping("/visits/{id}/cancel-booking")
    @PreAuthorize("hasAnyAuthority('opd:appoint','opd:register')")
    @Audited(action = "CANCEL_BOOKING", module = "OPD", targetType = "VISIT")
    public ApiResult<VisitVO> cancelBooking(@PathVariable Long id, @RequestBody(required = false) ReasonForm f) {
        return ApiResult.ok(reg.cancelBooking(id, f == null ? null : f.reason()));
    }

    @PostMapping("/visits/{id}/cancel-payment")
    @PreAuthorize("hasAuthority('opd:register')")
    @Audited(action = "CANCEL_PAYMENT", module = "OPD", targetType = "VISIT")
    public ApiResult<VisitVO> cancelPayment(@PathVariable Long id) { return ApiResult.ok(reg.cancelPayment(id)); }

    @PostMapping("/visits/{id}/cancel")
    @PreAuthorize("hasAuthority('opd:register')")
    @Audited(action = "CANCEL_REGISTRATION", module = "OPD", targetType = "VISIT")
    public ApiResult<RegResult> cancel(@PathVariable Long id, @RequestBody ReasonForm f) { return ApiResult.ok(reg.cancelRegistration(id, f.reason())); }

    @GetMapping("/visits")
    @PreAuthorize("hasAnyAuthority('opd:visit','opd:register','opd:appoint')")
    public ApiResult<PageResult<VisitVO>> visits(PageQuery q,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
                                                 @RequestParam(required = false) Long deptId, @RequestParam(required = false) Long doctorId,
                                                 @RequestParam(required = false) String status, @RequestParam(required = false) Long patientId,
                                                 @RequestParam(required = false) String keyword, @RequestParam(required = false) Long scheduleId) {
        return ApiResult.ok(reg.page(q, new VisitQuery(dateFrom, dateTo, deptId, doctorId, status, patientId, keyword, scheduleId)));
    }

    @GetMapping("/visits/{id}")
    @PreAuthorize("hasAnyAuthority('opd:visit','opd:register','opd:appoint')")
    public ApiResult<RegResult> visit(@PathVariable Long id) { return ApiResult.ok(reg.detail(id)); }

    // ------------------------------------------------------------------ 分诊叫号

    @GetMapping("/queue")
    @PreAuthorize("hasAuthority('opd:triage')")
    public ApiResult<List<QueueBoard>> queue(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                             @RequestParam(required = false) Long deptId) {
        return ApiResult.ok(queue.boards(date, deptId));
    }

    public record CheckInCode(String code) {}

    /** 签到：扫挂号单条码（就诊号）或传就诊 ID。 */
    @PostMapping("/queue/check-in")
    @PreAuthorize("hasAuthority('opd:triage')")
    @Audited(action = "SIGN_IN", module = "OPD", targetType = "VISIT")
    public ApiResult<QueueRow> signIn(@RequestBody CheckInCode f) { return ApiResult.ok(queue.checkIn(f.code())); }

    @PostMapping("/queue/{visitId}/undo-check-in")
    @PreAuthorize("hasAuthority('opd:triage')")
    @Audited(action = "UNDO_SIGN_IN", module = "OPD", targetType = "VISIT")
    public ApiResult<QueueRow> undoSignIn(@PathVariable Long visitId) { return ApiResult.ok(queue.undoCheckIn(visitId)); }

    @PostMapping("/queue/{visitId}/call")
    @PreAuthorize("hasAuthority('opd:triage')")
    @Audited(action = "CALL", module = "OPD", targetType = "VISIT")
    public ApiResult<QueueRow> call(@PathVariable Long visitId) { return ApiResult.ok(queue.call(visitId)); }

    @PostMapping("/queue/schedules/{scheduleId}/call-next")
    @PreAuthorize("hasAuthority('opd:triage')")
    @Audited(action = "CALL", module = "OPD", targetType = "SCHEDULE")
    public ApiResult<QueueRow> callNext(@PathVariable Long scheduleId) { return ApiResult.ok(queue.callNext(scheduleId)); }

    @PostMapping("/queue/{visitId}/recall")
    @PreAuthorize("hasAuthority('opd:triage')")
    @Audited(action = "RECALL", module = "OPD", targetType = "VISIT")
    public ApiResult<QueueRow> recall(@PathVariable Long visitId) { return ApiResult.ok(queue.recall(visitId)); }

    @PostMapping("/queue/{visitId}/miss")
    @PreAuthorize("hasAuthority('opd:triage')")
    @Audited(action = "MISS", module = "OPD", targetType = "VISIT")
    public ApiResult<QueueRow> miss(@PathVariable Long visitId) { return ApiResult.ok(queue.miss(visitId)); }

    @PostMapping("/queue/{visitId}/priority")
    @PreAuthorize("hasAuthority('opd:triage')")
    @Audited(action = "PRIORITY", module = "OPD", targetType = "VISIT")
    public ApiResult<QueueRow> priority(@PathVariable Long visitId) { return ApiResult.ok(queue.prioritize(visitId)); }

    public record RoomAssign(Long roomId) {}

    @PutMapping("/schedules/{id}/room")
    @PreAuthorize("hasAnyAuthority('opd:triage','opd:schedule:edit')")
    @Audited(action = "ASSIGN_ROOM", module = "OPD", targetType = "SCHEDULE")
    public ApiResult<Void> assignRoom(@PathVariable Long id, @RequestBody RoomAssign f) { queue.assignRoom(id, f.roomId()); return ApiResult.ok(); }

    // ------------------------------------------------------------------ 诊室

    @GetMapping("/rooms")
    @PreAuthorize("hasAnyAuthority('opd:triage','opd:schedule','opd:screen')")
    public ApiResult<List<Room>> rooms(@RequestParam(required = false) Long deptId, @RequestParam(defaultValue = "false") boolean activeOnly) {
        return ApiResult.ok(queue.rooms(deptId, activeOnly));
    }

    @PostMapping("/rooms")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "CREATE", module = "OPD", targetType = "ROOM")
    public ApiResult<Room> createRoom(@RequestBody RoomForm f) { return ApiResult.ok(queue.saveRoom(null, f)); }

    @PutMapping("/rooms/{id}")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "UPDATE", module = "OPD", targetType = "ROOM")
    public ApiResult<Room> updateRoom(@PathVariable Long id, @RequestBody RoomForm f) { return ApiResult.ok(queue.saveRoom(id, f)); }

    @PutMapping("/rooms/{id}/status/{status}")
    @PreAuthorize("hasAuthority('opd:schedule:edit')")
    @Audited(action = "SET_STATUS", module = "OPD", targetType = "ROOM")
    public ApiResult<Void> roomStatus(@PathVariable Long id, @PathVariable int status) { queue.setRoomStatus(id, status); return ApiResult.ok(); }

    // ------------------------------------------------------------------ 叫号屏

    @GetMapping("/screen")
    @PreAuthorize("hasAuthority('opd:screen')")
    public ApiResult<Screen> screen(@RequestParam List<Long> deptIds) { return ApiResult.ok(queue.screen(deptIds)); }
}
