package com.his.emr;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/**
 * 电子病历：文书书写、审签、版本、模板（emr:write）；病历质控（emr:qc）：查阅全院病历、质控退回、审批解锁。
 * 查阅类接口两种权限都可用，方法上的权限覆盖类上的。
 */
@RestController
@RequestMapping("/api/emr")
@PreAuthorize("hasAuthority('emr:write')")
public class EmrController {
    private static final String READ = "hasAnyAuthority('emr:write','emr:qc','emr:finalqc','emr:archive')";
    private final EmrService s;
    private final EmrQcService qc;
    private final com.his.exam.ReportService reports;

    public EmrController(EmrService s, EmrQcService qc, com.his.exam.ReportService reports) { this.s = s; this.qc = qc; this.reports = reports; }

    // ------------------------------------------------------------------ 书写时限与环节质控（EMR-06/08）
    @GetMapping("/admissions/{admissionId}/time-limits")
    @PreAuthorize(READ)
    public ApiResult<EmrQcService.AdmissionCheck> timeLimits(@PathVariable Long admissionId) { return ApiResult.ok(qc.forAdmission(admissionId)); }

    /** 多个住院的问题数，ids 逗号分隔 */
    @GetMapping("/time-limits/summary")
    public ApiResult<java.util.Map<Long, EmrQcService.Summary>> timeSummary(@RequestParam List<Long> ids) { return ApiResult.ok(qc.summaries(ids)); }

    @GetMapping("/time-limits/mine")
    public ApiResult<List<EmrQcService.Reminder>> myReminders() { return ApiResult.ok(qc.mine()); }

    @GetMapping("/qc/running")
    @PreAuthorize("hasAuthority('emr:qc')")
    public ApiResult<List<EmrQcService.RunningRow>> running(@RequestParam(required = false) Long deptId, @RequestParam(required = false) String keyword,
                                                            @RequestParam(defaultValue = "false") boolean issuesOnly) {
        return ApiResult.ok(qc.running(deptId, keyword, issuesOnly));
    }

    @GetMapping("/qc/rules")
    @PreAuthorize(READ)
    public ApiResult<List<EmrQcService.RuleRow>> rules() { return ApiResult.ok(qc.rules()); }

    @PutMapping("/qc/rules/{id}")
    @PreAuthorize("hasAuthority('emr:qc')")
    @Audited(action = "QC_RULE_UPDATE", module = "EMR", targetType = "EMR_QC_RULE")
    public ApiResult<EmrQcService.RuleRow> updateRule(@PathVariable Long id, @RequestBody EmrQcService.RuleForm f) {
        return ApiResult.ok(qc.updateRule(id, f));
    }

    // ------------------------------------------------------------------ 查阅
    @GetMapping("/context")
    @PreAuthorize(READ)
    public ApiResult<EmrService.Context> context() { return ApiResult.ok(s.context()); }

    @GetMapping("/documents")
    @PreAuthorize(READ)
    public ApiResult<List<EmrService.DocRow>> list(@RequestParam Long patientId) { return ApiResult.ok(s.list(patientId)); }

    @GetMapping("/documents/{id}")
    @PreAuthorize(READ)
    public ApiResult<EmrService.DocDetail> get(@PathVariable Long id) { return ApiResult.ok(s.get(id)); }

    @GetMapping("/admissions/{admissionId}/documents")
    @PreAuthorize(READ)
    public ApiResult<List<EmrService.DocRow>> byAdmission(@PathVariable Long admissionId) { return ApiResult.ok(s.listByAdmission(admissionId)); }

    @GetMapping("/documents/{id}/versions")
    @PreAuthorize(READ)
    public ApiResult<List<EmrService.VersionRow>> versions(@PathVariable Long id) { return ApiResult.ok(s.versions(id)); }

    @GetMapping("/documents/{id}/versions/{no}")
    @PreAuthorize(READ)
    public ApiResult<EmrService.VersionDetail> version(@PathVariable Long id, @PathVariable int no) { return ApiResult.ok(s.version(id, no)); }

    @GetMapping("/documents/{id}/logs")
    @PreAuthorize(READ)
    public ApiResult<List<EmrService.LogRow>> logs(@PathVariable Long id) { return ApiResult.ok(s.logs(id)); }

    @GetMapping("/templates")
    @PreAuthorize(READ)
    public ApiResult<List<EmrService.TemplateRow>> templates(@RequestParam(required = false) String docType) { return ApiResult.ok(s.templates(docType)); }

    @GetMapping("/templates/{id}")
    @PreAuthorize(READ)
    public ApiResult<EmrEntities.EmrTemplate> template(@PathVariable Long id) { return ApiResult.ok(s.template(id)); }

    // ------------------------------------------------------------------ 书写（emr:write）
    @GetMapping("/pending-sign")
    public ApiResult<List<EmrService.PendingRow>> pendingSign() { return ApiResult.ok(s.pendingSign()); }

    @PostMapping("/documents")
    @Audited(action = "CREATE", module = "EMR", targetType = "EMR_DOCUMENT")
    public ApiResult<EmrService.DocDetail> create(@RequestBody EmrService.CreateForm f) { return ApiResult.ok(s.create(f)); }

    @PutMapping("/documents/{id}")
    @Audited(action = "UPDATE", module = "EMR", targetType = "EMR_DOCUMENT")
    public ApiResult<EmrService.DocDetail> save(@PathVariable Long id, @RequestBody EmrService.SaveForm f) { return ApiResult.ok(s.save(id, f)); }

    @PostMapping("/documents/{id}/submit")
    @Audited(action = "SUBMIT", module = "EMR", targetType = "EMR_DOCUMENT")
    public ApiResult<EmrService.DocDetail> submit(@PathVariable Long id, @RequestBody EmrService.SaveForm f) { return ApiResult.ok(s.submit(id, f)); }

    @PostMapping("/documents/{id}/sign")
    @Audited(action = "SIGN", module = "EMR", targetType = "EMR_DOCUMENT")
    public ApiResult<EmrService.DocDetail> sign(@PathVariable Long id, @RequestBody EmrService.SaveForm f) { return ApiResult.ok(s.sign(id, f)); }

    @PostMapping("/documents/{id}/return")
    @Audited(action = "RETURN", module = "EMR", targetType = "EMR_DOCUMENT")
    public ApiResult<EmrService.DocDetail> returnSign(@PathVariable Long id, @RequestBody EmrService.ReturnForm f) { return ApiResult.ok(s.returnSign(id, f)); }

    @DeleteMapping("/documents/{id}")
    @Audited(action = "DELETE", module = "EMR", targetType = "EMR_DOCUMENT")
    public ApiResult<Void> delete(@PathVariable Long id) { s.deleteDraft(id); return ApiResult.ok(); }

    /** 本次就诊 / 住院已出的检验检查报告（病历中引用）。 */
    @GetMapping("/reports")
    public ApiResult<List<com.his.exam.ExamViews.Detail>> reports(@RequestParam(required = false) Long visitId,
                                                                 @RequestParam(required = false) Long admissionId) {
        return ApiResult.ok(reports.encounterReports(visitId, admissionId));
    }

    @PostMapping("/documents/{id}/unlock-request")
    @Audited(action = "UNLOCK_REQUEST", module = "EMR", targetType = "EMR_DOCUMENT")
    public ApiResult<EmrService.DocDetail> requestUnlock(@PathVariable Long id, @RequestBody EmrService.UnlockForm f) {
        return ApiResult.ok(s.requestUnlock(id, f));
    }

    @PostMapping("/unlock-requests/{id}/cancel")
    @Audited(action = "UNLOCK_CANCEL", module = "EMR", targetType = "EMR_UNLOCK")
    public ApiResult<Void> cancelUnlock(@PathVariable Long id) { s.cancelUnlock(id); return ApiResult.ok(); }

    /** 解锁申请列表。mine=true：本人的申请（医师）；否则全部（质控员）。 */
    @GetMapping("/unlock-requests")
    @PreAuthorize(READ)
    public ApiResult<List<EmrService.UnlockRow>> unlockRequests(@RequestParam(required = false) String status,
                                                               @RequestParam(defaultValue = "false") boolean mine) {
        return ApiResult.ok(s.unlockRequests(status, mine));
    }

    @PostMapping("/templates")
    @Audited(action = "CREATE", module = "EMR", targetType = "EMR_TEMPLATE")
    public ApiResult<EmrService.TemplateRow> createTemplate(@RequestBody EmrService.TemplateForm f) { return ApiResult.ok(s.saveTemplate(null, f)); }

    @PutMapping("/templates/{id}")
    @Audited(action = "UPDATE", module = "EMR", targetType = "EMR_TEMPLATE")
    public ApiResult<EmrService.TemplateRow> updateTemplate(@PathVariable Long id, @RequestBody EmrService.TemplateForm f) {
        return ApiResult.ok(s.saveTemplate(id, f));
    }

    // ------------------------------------------------------------------ 质控（emr:qc）
    @GetMapping("/qc/documents")
    @PreAuthorize("hasAuthority('emr:qc')")
    public ApiResult<PageResult<EmrService.QcRow>> qcSearch(PageQuery q, @RequestParam(required = false) String keyword,
                                                           @RequestParam(required = false) Long deptId,
                                                           @RequestParam(required = false) String docType,
                                                           @RequestParam(required = false) String status,
                                                           @RequestParam(required = false) String scope,
                                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(s.qcSearch(q, keyword, deptId, docType, status, scope, from, to));
    }

    @PostMapping("/documents/{id}/qc-return")
    @PreAuthorize("hasAuthority('emr:qc')")
    @Audited(action = "QC_RETURN", module = "EMR", targetType = "EMR_DOCUMENT")
    public ApiResult<EmrService.DocDetail> qcReturn(@PathVariable Long id, @RequestBody EmrService.ReturnForm f) {
        return ApiResult.ok(s.qcReturn(id, f));
    }

    @PostMapping("/unlock-requests/{id}/approve")
    @PreAuthorize("hasAuthority('emr:qc')")
    @Audited(action = "UNLOCK_APPROVE", module = "EMR", targetType = "EMR_UNLOCK")
    public ApiResult<Void> approveUnlock(@PathVariable Long id, @RequestBody(required = false) EmrService.ReturnForm f) {
        s.approveUnlock(id, f); return ApiResult.ok();
    }

    @PostMapping("/unlock-requests/{id}/reject")
    @PreAuthorize("hasAuthority('emr:qc')")
    @Audited(action = "UNLOCK_REJECT", module = "EMR", targetType = "EMR_UNLOCK")
    public ApiResult<Void> rejectUnlock(@PathVariable Long id, @RequestBody EmrService.ReturnForm f) {
        s.rejectUnlock(id, f); return ApiResult.ok();
    }
}
