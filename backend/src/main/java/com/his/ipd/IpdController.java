package com.his.ipd;

import com.his.audit.Audited;
import com.his.billing.SettlementService;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.ipd.AdmissionService.*;
import com.his.ipd.AdmitNoticeService.NoticeForm;
import com.his.ipd.AdmitNoticeService.NoticeVO;
import com.his.ipd.BedService.BatchForm;
import com.his.ipd.BedService.BedVO;
import com.his.opd.RegistrationService;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.StaffService;
import com.his.system.service.ParamService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 住院：入院证、入院登记、押金、病区床位、床位维护。 */
@RestController
@RequestMapping("/api/ipd")
public class IpdController {
    private static final String VIEW = "hasAnyAuthority('ipd:admit','ipd:inpatients','ipd:ward')";

    private final AdmissionService admissions;
    private final AdmitNoticeService notices;
    private final BedService beds;
    private final DeptService depts;
    private final StaffService staff;
    private final RegistrationService registration;
    private final ParamService params;

    public IpdController(AdmissionService admissions, AdmitNoticeService notices, BedService beds, DeptService depts, StaffService staff,
                         RegistrationService registration, ParamService params) {
        this.admissions = admissions; this.notices = notices; this.beds = beds; this.depts = depts; this.staff = staff;
        this.registration = registration; this.params = params;
    }

    public record IpdSettings(int depositWarnAmount, int defaultDeposit) {}

    @GetMapping("/settings")
    @PreAuthorize("hasAnyAuthority('ipd:admit','ipd:inpatients','ipd:ward','ipd:notice')")
    public ApiResult<IpdSettings> settings() {
        return ApiResult.ok(new IpdSettings(params.getInt("ipd.depositWarnAmount", 1000), params.getInt("ipd.defaultDeposit", 3000)));
    }

    // ------------------------------------------------------------------ 入院证

    @PostMapping("/notices")
    @PreAuthorize("hasAuthority('ipd:notice')")
    @Audited(action = "CREATE", module = "IPD", targetType = "ADMIT_NOTICE")
    public ApiResult<NoticeVO> issueNotice(@RequestBody NoticeForm f) { return ApiResult.ok(notices.issue(f)); }

    @PostMapping("/notices/{id}/cancel")
    @PreAuthorize("hasAnyAuthority('ipd:notice','ipd:admit')")
    @Audited(action = "CANCEL", module = "IPD", targetType = "ADMIT_NOTICE")
    public ApiResult<NoticeVO> cancelNotice(@PathVariable Long id, @RequestBody(required = false) ReasonForm f) {
        return ApiResult.ok(notices.cancel(id, f == null ? null : f.reason()));
    }

    @GetMapping("/notices/pending")
    @PreAuthorize("hasAuthority('ipd:admit')")
    public ApiResult<List<NoticeVO>> pendingNotices(@RequestParam(required = false) String keyword) { return ApiResult.ok(notices.pending(keyword)); }

    @GetMapping("/notices")
    @PreAuthorize("hasAnyAuthority('ipd:notice','ipd:admit')")
    public ApiResult<List<NoticeVO>> patientNotices(@RequestParam Long patientId) { return ApiResult.ok(notices.ofPatient(patientId)); }

    @GetMapping("/notices/{id}")
    @PreAuthorize("hasAnyAuthority('ipd:notice','ipd:admit')")
    public ApiResult<NoticeVO> notice(@PathVariable Long id) { return ApiResult.ok(notices.view(id)); }

    // ------------------------------------------------------------------ 入院登记与押金

    /** 医保人员信息查询（1101），与挂号相同。 */
    @PostMapping("/ins-person")
    @PreAuthorize("hasAuthority('ipd:admit')")
    public ApiResult<RegistrationService.InsPersonVO> insPerson(@RequestBody RegistrationService.InsPersonForm f) {
        return ApiResult.ok(registration.insPerson(f));
    }

    @PostMapping("/admissions")
    @PreAuthorize("hasAuthority('ipd:admit')")
    @Audited(action = "CREATE", module = "IPD", targetType = "ADMISSION")
    public ApiResult<AdmissionVO> register(@RequestBody RegisterForm f) { return ApiResult.ok(admissions.register(f)); }

    @GetMapping("/admissions")
    @PreAuthorize(VIEW)
    public ApiResult<PageResult<AdmissionVO>> page(PageQuery q, @RequestParam(required = false) Long wardId,
                                                   @RequestParam(required = false) Long deptId, @RequestParam(required = false) String status,
                                                   @RequestParam(required = false) String keyword, @RequestParam(required = false) Boolean lowBalance,
                                                   @RequestParam(required = false) Boolean mine) {
        return ApiResult.ok(admissions.page(q, new Query(wardId, deptId, status, keyword, lowBalance, mine)));
    }

    @GetMapping("/admissions/active")
    @PreAuthorize("hasAnyAuthority('ipd:admit','ipd:inpatients','ipd:ward','ipd:notice')")
    public ApiResult<AdmissionVO> active(@RequestParam Long patientId) { return ApiResult.ok(admissions.activeOf(patientId)); }

    @GetMapping("/admissions/{id}")
    @PreAuthorize(VIEW)
    public ApiResult<DetailVO> detail(@PathVariable Long id) { return ApiResult.ok(admissions.detail(id)); }

    @PostMapping("/admissions/{id}/deposits")
    @PreAuthorize("hasAuthority('ipd:deposit')")
    @Audited(action = "CREATE", module = "IPD", targetType = "DEPOSIT")
    public ApiResult<SettlementService.SettlementVO> collectDeposit(@PathVariable Long id, @RequestBody AmountForm f) {
        return ApiResult.ok(admissions.collectDeposit(id, f.amount()));
    }

    @PostMapping("/admissions/{id}/deposits/{settlementId}/cancel")
    @PreAuthorize("hasAuthority('ipd:deposit')")
    @Audited(action = "CANCEL", module = "IPD", targetType = "DEPOSIT")
    public ApiResult<Void> cancelDeposit(@PathVariable Long id, @PathVariable Long settlementId) {
        admissions.cancelDeposit(id, settlementId);
        return ApiResult.ok(null);
    }

    @PostMapping("/admissions/{id}/deposits/{settlementId}/refund")
    @PreAuthorize("hasAuthority('ipd:deposit')")
    @Audited(action = "REFUND", module = "IPD", targetType = "DEPOSIT")
    public ApiResult<SettlementService.SettlementVO> refundDeposit(@PathVariable Long id, @PathVariable Long settlementId, @RequestBody ReasonForm f) {
        return ApiResult.ok(admissions.refundDeposit(id, settlementId, f.reason()));
    }

    @PostMapping("/admissions/{id}/cancel")
    @PreAuthorize("hasAuthority('ipd:admit:cancel')")
    @Audited(action = "CANCEL", module = "IPD", targetType = "ADMISSION")
    public ApiResult<AdmissionVO> cancel(@PathVariable Long id, @RequestBody ReasonForm f) { return ApiResult.ok(admissions.cancel(id, f.reason())); }

    // ------------------------------------------------------------------ 病区

    @PostMapping("/admissions/{id}/ward-in")
    @PreAuthorize("hasAuthority('ipd:ward')")
    @Audited(action = "WARD_IN", module = "IPD", targetType = "ADMISSION")
    public ApiResult<AdmissionVO> wardIn(@PathVariable Long id, @RequestBody WardInForm f) { return ApiResult.ok(admissions.wardIn(id, f)); }

    @PostMapping("/admissions/{id}/bed")
    @PreAuthorize("hasAuthority('ipd:ward')")
    @Audited(action = "CHANGE_BED", module = "IPD", targetType = "ADMISSION")
    public ApiResult<AdmissionVO> changeBed(@PathVariable Long id, @RequestBody BedForm f) { return ApiResult.ok(admissions.changeBed(id, f.bedId())); }

    @PostMapping("/admissions/{id}/care")
    @PreAuthorize("hasAuthority('ipd:ward')")
    @Audited(action = "UPDATE", module = "IPD", targetType = "ADMISSION")
    public ApiResult<AdmissionVO> care(@PathVariable Long id, @RequestBody CareForm f) { return ApiResult.ok(admissions.updateCare(id, f)); }

    // ------------------------------------------------------------------ 转科（IPD-03）

    @GetMapping("/admissions/{id}/transfer-check")
    @PreAuthorize("hasAuthority('ipd:transfer')")
    public ApiResult<CheckVO> transferCheck(@PathVariable Long id) { return ApiResult.ok(admissions.transferCheck(id)); }

    @PostMapping("/admissions/{id}/transfer-out")
    @PreAuthorize("hasAuthority('ipd:transfer')")
    @Audited(action = "TRANSFER_OUT", module = "IPD", targetType = "ADMISSION")
    public ApiResult<AdmissionVO> transferOut(@PathVariable Long id) { return ApiResult.ok(admissions.transferOut(id)); }

    @PostMapping("/admissions/{id}/transfer-in")
    @PreAuthorize("hasAuthority('ipd:transfer')")
    @Audited(action = "TRANSFER_IN", module = "IPD", targetType = "ADMISSION")
    public ApiResult<AdmissionVO> transferIn(@PathVariable Long id, @RequestBody ReceiveForm f) {
        return ApiResult.ok(admissions.receiveTransfer(id, f));
    }

    @PostMapping("/admissions/{id}/transfer-cancel")
    @PreAuthorize("hasAuthority('ipd:transfer')")
    @Audited(action = "CANCEL", module = "IPD", targetType = "TRANSFER")
    public ApiResult<AdmissionVO> transferCancel(@PathVariable Long id, @RequestBody(required = false) BackForm f) {
        return ApiResult.ok(admissions.cancelTransfer(id, f == null ? null : f.bedId()));
    }

    // ------------------------------------------------------------------ 出院核对（IPD-13）

    @GetMapping("/admissions/{id}/discharge-check")
    @PreAuthorize("hasAuthority('ipd:discharge')")
    public ApiResult<CheckVO> dischargeCheck(@PathVariable Long id) { return ApiResult.ok(admissions.dischargeCheck(id)); }

    @PostMapping("/admissions/{id}/discharge")
    @PreAuthorize("hasAuthority('ipd:discharge')")
    @Audited(action = "DISCHARGE", module = "IPD", targetType = "ADMISSION")
    public ApiResult<AdmissionVO> discharge(@PathVariable Long id) { return ApiResult.ok(admissions.discharge(id)); }

    @PostMapping("/admissions/{id}/discharge-cancel")
    @PreAuthorize("hasAuthority('ipd:discharge')")
    @Audited(action = "CANCEL", module = "IPD", targetType = "DISCHARGE")
    public ApiResult<AdmissionVO> dischargeCancel(@PathVariable Long id, @RequestBody BackForm f) {
        return ApiResult.ok(admissions.cancelDischarge(id, f.bedId(), f.reason()));
    }

    /** 病区列表（选择病区用）。 */
    @GetMapping("/bed-items")
    @PreAuthorize("hasAuthority('ipd:bed')")
    public ApiResult<List<BedService.BedItem>> bedItems() { return ApiResult.ok(beds.bedItems()); }

    @GetMapping("/wards")
    @PreAuthorize("hasAnyAuthority('ipd:admit','ipd:inpatients','ipd:ward','ipd:bed','ipd:notice')")
    public ApiResult<List<Dept>> wards() { return ApiResult.ok(depts.list(BedService.WARD, true)); }

    @GetMapping("/wards/{id}/board")
    @PreAuthorize("hasAuthority('ipd:ward')")
    public ApiResult<WardBoard> board(@PathVariable Long id) { return ApiResult.ok(admissions.board(id)); }

    /** 分床时可选的医生（科室）与护士（病区）。 */
    public record CareOptions(List<StaffService.StaffVO> doctors, List<StaffService.StaffVO> nurses) {}

    @GetMapping("/care-options")
    @PreAuthorize("hasAuthority('ipd:ward')")
    public ApiResult<CareOptions> careOptions(@RequestParam Long deptId, @RequestParam Long wardId) {
        return ApiResult.ok(new CareOptions(staff.options("DOCTOR", deptId), staff.options("NURSE", wardId)));
    }

    // ------------------------------------------------------------------ 床位维护

    @GetMapping("/beds")
    @PreAuthorize("hasAnyAuthority('ipd:bed','ipd:ward','ipd:admit')")
    public ApiResult<List<BedVO>> beds(@RequestParam Long wardId) { return ApiResult.ok(beds.list(wardId)); }

    @PostMapping("/beds")
    @PreAuthorize("hasAuthority('ipd:bed')")
    @Audited(action = "CREATE", module = "IPD", targetType = "BED")
    public ApiResult<BedVO> createBed(@RequestBody BedService.BedForm f) { return ApiResult.ok(beds.save(null, f)); }

    @PutMapping("/beds/{id}")
    @PreAuthorize("hasAuthority('ipd:bed')")
    @Audited(action = "UPDATE", module = "IPD", targetType = "BED")
    public ApiResult<BedVO> updateBed(@PathVariable Long id, @RequestBody BedService.BedForm f) { return ApiResult.ok(beds.save(id, f)); }

    @PostMapping("/beds/batch")
    @PreAuthorize("hasAuthority('ipd:bed')")
    @Audited(action = "CREATE", module = "IPD", targetType = "BED")
    public ApiResult<List<BedVO>> batchBeds(@RequestBody BatchForm f) { return ApiResult.ok(beds.batch(f)); }

    @PostMapping("/beds/{id}/enable")
    @PreAuthorize("hasAuthority('ipd:bed')")
    @Audited(action = "ENABLE", module = "IPD", targetType = "BED")
    public ApiResult<BedVO> enableBed(@PathVariable Long id) { return ApiResult.ok(beds.setEnabled(id, true)); }

    @PostMapping("/beds/{id}/disable")
    @PreAuthorize("hasAuthority('ipd:bed')")
    @Audited(action = "DISABLE", module = "IPD", targetType = "BED")
    public ApiResult<BedVO> disableBed(@PathVariable Long id) { return ApiResult.ok(beds.setEnabled(id, false)); }
}
