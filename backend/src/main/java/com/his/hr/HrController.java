package com.his.hr;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.i18n.Messages;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

/** 人事排班（OPS-04）：人员档案与证照到期预警、班次设置、科室周排班、我的排班。 */
@RestController
@RequestMapping("/api/hr")
public class HrController {
    public record ReasonForm(String reason) {}

    private final HrProfileService profiles;
    private final RosterService roster;
    private final HrExport export;
    private final Messages messages;

    public HrController(HrProfileService profiles, RosterService roster, HrExport export, Messages messages) {
        this.profiles = profiles; this.roster = roster; this.export = export; this.messages = messages;
    }

    private ResponseEntity<byte[]> xlsx(byte[] body, String key, Object... args) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(messages.get(key, args) + ".xlsx", StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(body);
    }

    // ---------------------------------------------------------------- 人员档案

    @GetMapping("/profiles")
    @PreAuthorize("hasAuthority('hr:profile')")
    public ApiResult<HrProfileService.ListResult> profiles(@RequestParam(required = false) String keyword, @RequestParam(required = false) Long deptId,
                                                           @RequestParam(required = false) String staffType, @RequestParam(required = false) String employType,
                                                           @RequestParam(required = false) Integer status, @RequestParam(defaultValue = "false") boolean warnOnly,
                                                           @RequestParam(defaultValue = "1") long page, @RequestParam(defaultValue = "20") long size) {
        return ApiResult.ok(profiles.list(keyword, deptId, staffType, employType, status, warnOnly, page, size));
    }

    @GetMapping("/profiles/export")
    @PreAuthorize("hasAuthority('hr:profile')")
    public ResponseEntity<byte[]> profilesExport(@RequestParam(required = false) String keyword, @RequestParam(required = false) Long deptId,
                                                 @RequestParam(required = false) String staffType, @RequestParam(required = false) String employType,
                                                 @RequestParam(required = false) Integer status, @RequestParam(defaultValue = "false") boolean warnOnly) {
        return xlsx(export.profiles(profiles.all(keyword, deptId, staffType, employType, status, warnOnly), profiles.warnDays()), "hr.x.profileFile",
                LocalDate.now());
    }

    @GetMapping("/profiles/{staffId}")
    @PreAuthorize("hasAuthority('hr:profile')")
    public ApiResult<HrProfileService.Detail> profile(@PathVariable Long staffId) { return ApiResult.ok(profiles.detail(staffId)); }

    @PutMapping("/profiles/{staffId}")
    @PreAuthorize("hasAuthority('hr:profile:edit')")
    @Audited(action = "UPDATE", module = "HR", targetType = "HR_PROFILE")
    public ApiResult<HrProfileService.Detail> saveProfile(@PathVariable Long staffId, @RequestBody HrProfileService.ProfileForm f) {
        return ApiResult.ok(profiles.saveProfile(staffId, f));
    }

    @PostMapping("/certs")
    @PreAuthorize("hasAuthority('hr:profile:edit')")
    @Audited(action = "CREATE", module = "HR", targetType = "HR_CERT")
    public ApiResult<HrProfileService.CertVO> addCert(@RequestBody HrProfileService.CertForm f) { return ApiResult.ok(profiles.addCert(f)); }

    @PutMapping("/certs/{id}")
    @PreAuthorize("hasAuthority('hr:profile:edit')")
    @Audited(action = "UPDATE", module = "HR", targetType = "HR_CERT")
    public ApiResult<HrProfileService.CertVO> updateCert(@PathVariable Long id, @RequestBody HrProfileService.CertForm f) {
        return ApiResult.ok(profiles.updateCert(id, f));
    }

    @DeleteMapping("/certs/{id}")
    @PreAuthorize("hasAuthority('hr:profile:edit')")
    @Audited(action = "DELETE", module = "HR", targetType = "HR_CERT")
    public ApiResult<Void> deleteCert(@PathVariable Long id) {
        profiles.deleteCert(id);
        return ApiResult.ok(null);
    }

    // ---------------------------------------------------------------- 班次

    @GetMapping("/shifts")
    @PreAuthorize("hasAnyAuthority('hr:roster', 'hr:shift:edit')")
    public ApiResult<List<RosterService.ShiftVO>> shifts() { return ApiResult.ok(roster.shifts()); }

    @PostMapping("/shifts")
    @PreAuthorize("hasAuthority('hr:shift:edit')")
    @Audited(action = "CREATE", module = "HR", targetType = "HR_SHIFT")
    public ApiResult<RosterService.ShiftVO> addShift(@RequestBody RosterService.ShiftForm f) { return ApiResult.ok(roster.saveShift(null, f)); }

    @PutMapping("/shifts/{id}")
    @PreAuthorize("hasAuthority('hr:shift:edit')")
    @Audited(action = "UPDATE", module = "HR", targetType = "HR_SHIFT")
    public ApiResult<RosterService.ShiftVO> updateShift(@PathVariable Long id, @RequestBody RosterService.ShiftForm f) {
        return ApiResult.ok(roster.saveShift(id, f));
    }

    // ---------------------------------------------------------------- 排班

    @GetMapping("/roster/depts")
    @PreAuthorize("hasAuthority('hr:roster')")
    public ApiResult<List<RosterService.DeptOption>> rosterDepts() { return ApiResult.ok(roster.depts()); }

    @GetMapping("/roster/week")
    @PreAuthorize("hasAuthority('hr:roster')")
    public ApiResult<RosterService.Week> week(@RequestParam Long deptId, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResult.ok(roster.week(deptId, date));
    }

    @GetMapping("/roster/week/export")
    @PreAuthorize("hasAuthority('hr:roster')")
    public ResponseEntity<byte[]> weekExport(@RequestParam Long deptId, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        RosterService.Week w = roster.week(deptId, date);
        return xlsx(export.week(w), "hr.x.weekFile", RosterService.pick(w.deptName(), w.deptNameEn()), w.weekStart());
    }

    @PutMapping("/roster/cell")
    @PreAuthorize("hasAuthority('hr:roster:edit')")
    @Audited(action = "UPDATE", module = "HR", targetType = "HR_ROSTER")
    public ApiResult<RosterService.Week> setCell(@RequestBody RosterService.CellForm f) { return ApiResult.ok(roster.setCell(f)); }

    @PostMapping("/roster/copy")
    @PreAuthorize("hasAuthority('hr:roster:edit')")
    @Audited(action = "COPY", module = "HR", targetType = "HR_ROSTER")
    public ApiResult<RosterService.CopyResult> copy(@RequestParam Long deptId, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResult.ok(roster.copyLastWeek(deptId, date));
    }

    @PostMapping("/roster/publish")
    @PreAuthorize("hasAuthority('hr:roster:edit')")
    @Audited(action = "PUBLISH", module = "HR", targetType = "HR_ROSTER")
    public ApiResult<RosterService.Week> publish(@RequestParam Long deptId, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResult.ok(roster.publish(deptId, date));
    }

    @PostMapping("/roster/unpublish")
    @PreAuthorize("hasAuthority('hr:roster:edit')")
    @Audited(action = "UNPUBLISH", module = "HR", targetType = "HR_ROSTER")
    public ApiResult<RosterService.Week> unpublish(@RequestParam Long deptId, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                                   @RequestBody(required = false) ReasonForm f) {
        return ApiResult.ok(roster.unpublish(deptId, date, f == null ? null : f.reason()));
    }

    @GetMapping("/roster/my")
    @PreAuthorize("hasAuthority('hr:roster')")
    public ApiResult<List<RosterService.MyItem>> my(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                    @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(roster.my(from, to));
    }
}
