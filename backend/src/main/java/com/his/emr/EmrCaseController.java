package com.his.emr;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/**
 * 终末质控（emr:finalqc）与病案归档（emr:archive）。医师（emr:write）查看本人负责的整改并标记已整改。
 */
@RestController
@RequestMapping("/api/emr")
public class EmrCaseController {
    private static final String READ = "hasAnyAuthority('emr:write','emr:qc','emr:finalqc','emr:archive')";
    private static final String FQC = "hasAuthority('emr:finalqc')";
    private static final String ARC = "hasAuthority('emr:archive')";
    private final EmrCaseService s;

    public EmrCaseController(EmrCaseService s) { this.s = s; }

    // ------------------------------------------------------------------ 查看
    @GetMapping("/cases/admission/{admissionId}")
    @PreAuthorize(READ)
    public ApiResult<EmrCaseService.CaseVO> byAdmission(@PathVariable Long admissionId) { return ApiResult.ok(s.byAdmission(admissionId)); }

    @GetMapping("/score-items")
    @PreAuthorize("hasAnyAuthority('emr:finalqc','emr:archive','emr:qc')")
    public ApiResult<List<EmrCaseService.ItemRow>> items(@RequestParam(defaultValue = "false") boolean enabledOnly) {
        return ApiResult.ok(s.items(enabledOnly));
    }

    @GetMapping("/final-qc/worklist")
    @PreAuthorize("hasAnyAuthority('emr:finalqc','emr:archive')")
    public ApiResult<EmrCaseService.Worklist> worklist(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                       @RequestParam(required = false) Long deptId,
                                                       @RequestParam(required = false) String keyword,
                                                       @RequestParam(required = false) String status) {
        return ApiResult.ok(s.worklist(from, to, deptId, keyword, status));
    }

    @GetMapping("/final-qc/stats")
    @PreAuthorize("hasAnyAuthority('emr:finalqc','emr:archive')")
    public ApiResult<EmrCaseService.Stats> stats(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(s.stats(from, to));
    }

    // ------------------------------------------------------------------ 评分标准
    @PostMapping("/score-items")
    @PreAuthorize(FQC)
    @Audited(action = "CREATE", module = "EMR", targetType = "EMR_SCORE_ITEM")
    public ApiResult<EmrCaseService.ItemRow> createItem(@RequestBody EmrCaseService.ItemForm f) { return ApiResult.ok(s.saveItem(null, f)); }

    @PutMapping("/score-items/{id}")
    @PreAuthorize(FQC)
    @Audited(action = "UPDATE", module = "EMR", targetType = "EMR_SCORE_ITEM")
    public ApiResult<EmrCaseService.ItemRow> updateItem(@PathVariable Long id, @RequestBody EmrCaseService.ItemForm f) {
        return ApiResult.ok(s.saveItem(id, f));
    }

    // ------------------------------------------------------------------ 评审
    @PostMapping("/final-qc/admission/{admissionId}/start")
    @PreAuthorize(FQC)
    @Audited(action = "FQC_START", module = "EMR", targetType = "EMR_CASE")
    public ApiResult<EmrCaseService.CaseVO> start(@PathVariable Long admissionId) { return ApiResult.ok(s.start(admissionId)); }

    @PostMapping("/final-qc/cases/{id}/recheck")
    @PreAuthorize(FQC)
    @Audited(action = "FQC_RECHECK", module = "EMR", targetType = "EMR_CASE")
    public ApiResult<EmrCaseService.CaseVO> recheck(@PathVariable Long id) { return ApiResult.ok(s.recheck(id)); }

    @PostMapping("/final-qc/cases/{id}/defects")
    @PreAuthorize(FQC)
    @Audited(action = "FQC_DEFECT_ADD", module = "EMR", targetType = "EMR_CASE")
    public ApiResult<EmrCaseService.CaseVO> addDefect(@PathVariable Long id, @RequestBody EmrCaseService.DefectForm f) {
        return ApiResult.ok(s.addDefect(id, f));
    }

    @PutMapping("/final-qc/defects/{id}")
    @PreAuthorize(FQC)
    @Audited(action = "FQC_DEFECT_UPDATE", module = "EMR", targetType = "EMR_CASE_DEFECT")
    public ApiResult<EmrCaseService.CaseVO> updateDefect(@PathVariable Long id, @RequestBody EmrCaseService.DefectForm f) {
        return ApiResult.ok(s.updateDefect(id, f));
    }

    @DeleteMapping("/final-qc/defects/{id}")
    @PreAuthorize(FQC)
    @Audited(action = "FQC_DEFECT_DELETE", module = "EMR", targetType = "EMR_CASE_DEFECT")
    public ApiResult<EmrCaseService.CaseVO> deleteDefect(@PathVariable Long id) { return ApiResult.ok(s.deleteDefect(id)); }

    @PostMapping("/final-qc/cases/{id}/return")
    @PreAuthorize(FQC)
    @Audited(action = "FQC_RETURN", module = "EMR", targetType = "EMR_CASE")
    public ApiResult<EmrCaseService.CaseVO> returnForFix(@PathVariable Long id, @RequestBody(required = false) EmrCaseService.CommentForm f) {
        return ApiResult.ok(s.returnForFix(id, f));
    }

    @PostMapping("/final-qc/cases/{id}/pass")
    @PreAuthorize(FQC)
    @Audited(action = "FQC_PASS", module = "EMR", targetType = "EMR_CASE")
    public ApiResult<EmrCaseService.CaseVO> pass(@PathVariable Long id, @RequestBody(required = false) EmrCaseService.CommentForm f) {
        return ApiResult.ok(s.pass(id, f));
    }

    @PostMapping("/final-qc/cases/{id}/reopen")
    @PreAuthorize(FQC)
    @Audited(action = "FQC_REOPEN", module = "EMR", targetType = "EMR_CASE")
    public ApiResult<EmrCaseService.CaseVO> reopen(@PathVariable Long id, @RequestBody EmrCaseService.CommentForm f) {
        return ApiResult.ok(s.reopen(id, f));
    }

    @PostMapping("/final-qc/defects/{id}/verify")
    @PreAuthorize(FQC)
    @Audited(action = "FQC_VERIFY", module = "EMR", targetType = "EMR_CASE_DEFECT")
    public ApiResult<EmrCaseService.CaseVO> verify(@PathVariable Long id) { return ApiResult.ok(s.verify(id)); }

    @PostMapping("/final-qc/defects/{id}/reject")
    @PreAuthorize(FQC)
    @Audited(action = "FQC_REJECT", module = "EMR", targetType = "EMR_CASE_DEFECT")
    public ApiResult<EmrCaseService.CaseVO> reject(@PathVariable Long id, @RequestBody EmrCaseService.CommentForm f) {
        return ApiResult.ok(s.reject(id, f));
    }

    // ------------------------------------------------------------------ 医师整改
    @GetMapping("/final-qc/mine")
    @PreAuthorize("hasAuthority('emr:write')")
    public ApiResult<List<EmrCaseService.MineRow>> mine() { return ApiResult.ok(s.mine()); }

    @PostMapping("/final-qc/defects/{id}/fix")
    @PreAuthorize("hasAuthority('emr:write')")
    @Audited(action = "FQC_FIX", module = "EMR", targetType = "EMR_CASE_DEFECT")
    public ApiResult<EmrCaseService.CaseVO> fix(@PathVariable Long id, @RequestBody(required = false) EmrCaseService.CommentForm f) {
        return ApiResult.ok(s.fix(id, f));
    }

    // ------------------------------------------------------------------ 归档
    @GetMapping("/archive/search")
    @PreAuthorize(ARC)
    public ApiResult<List<EmrCaseService.WorkRow>> archived(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                            @RequestParam(required = false) Long deptId,
                                                            @RequestParam(required = false) String keyword,
                                                            @RequestParam(required = false) String diagnosis,
                                                            @RequestParam(required = false) String grade) {
        return ApiResult.ok(s.archived(from, to, deptId, keyword, diagnosis, grade));
    }

    @PostMapping("/archive/admission/{admissionId}")
    @PreAuthorize(ARC)
    @Audited(action = "ARCHIVE", module = "EMR", targetType = "EMR_CASE")
    public ApiResult<EmrCaseService.CaseVO> archive(@PathVariable Long admissionId) { return ApiResult.ok(s.archive(admissionId)); }

    @PostMapping("/archive/admission/{admissionId}/revoke")
    @PreAuthorize(ARC)
    @Audited(action = "UNARCHIVE", module = "EMR", targetType = "EMR_CASE")
    public ApiResult<EmrCaseService.CaseVO> unarchive(@PathVariable Long admissionId, @RequestBody EmrCaseService.CommentForm f) {
        return ApiResult.ok(s.unarchive(admissionId, f));
    }

    @PostMapping("/archive/admission/{admissionId}/access")
    @PreAuthorize(ARC)
    @Audited(action = "ARCHIVE_ACCESS", module = "EMR", targetType = "EMR_CASE")
    public ApiResult<Void> access(@PathVariable Long admissionId, @RequestBody EmrCaseService.AccessForm f) {
        s.recordAccess(admissionId, f); return ApiResult.ok();
    }

    @GetMapping("/archive/access")
    @PreAuthorize(ARC)
    public ApiResult<List<EmrCaseService.AccessRow>> accessLog(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                               @RequestParam(required = false) Long admissionId) {
        return ApiResult.ok(s.accessLog(from, to, admissionId));
    }
}
