package com.his.nursing;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.nursing.AssessmentService.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 护理评估（录入 ipd:assess；医生站、住院患者查询、护理文书可查看；复评规则维护 ipd:assess:rule）。 */
@RestController
@RequestMapping("/api/nursing")
public class AssessmentController {
    private static final String VIEW = "hasAnyAuthority('ipd:assess','ipd:nursing','ipd:order','ipd:inpatients')";
    private static final String EDIT = "hasAuthority('ipd:assess')";
    private final AssessmentService service;

    public AssessmentController(AssessmentService service) { this.service = service; }

    public record ReasonBody(String reason) {}

    @GetMapping("/assess-scales")
    @PreAuthorize(VIEW)
    public ApiResult<List<ScaleVO>> scales() { return ApiResult.ok(service.scales()); }

    @PutMapping("/assess-rules")
    @PreAuthorize("hasAuthority('ipd:assess:rule')")
    @Audited(action = "UPDATE", module = "NURSING", targetType = "ASSESS_RULE")
    public ApiResult<List<ScaleVO>> saveRules(@RequestBody List<RuleForm> list) { return ApiResult.ok(service.saveRules(list)); }

    @GetMapping("/wards/{wardId}/assess")
    @PreAuthorize("hasAnyAuthority('ipd:assess','ipd:nursing')")
    public ApiResult<List<WardRow>> ward(@PathVariable Long wardId) { return ApiResult.ok(service.ward(wardId)); }

    @GetMapping("/admissions/{id}/assess")
    @PreAuthorize(VIEW)
    public ApiResult<PatientAssess> forAdmission(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean includeVoided) {
        return ApiResult.ok(service.forAdmission(id, includeVoided));
    }

    @PostMapping("/admissions/{id}/assess")
    @PreAuthorize(EDIT)
    @Audited(action = "CREATE", module = "NURSING", targetType = "ASSESSMENT")
    public ApiResult<AssessVO> create(@PathVariable Long id, @RequestBody AssessForm f) { return ApiResult.ok(service.create(id, f)); }

    @PostMapping("/admissions/{id}/assess/admission")
    @PreAuthorize(EDIT)
    @Audited(action = "CREATE", module = "NURSING", targetType = "ASSESSMENT")
    public ApiResult<List<AssessVO>> createAdmission(@PathVariable Long id, @RequestBody AdmissionForm f) {
        return ApiResult.ok(service.createAdmission(id, f));
    }

    @PutMapping("/assess/{id}")
    @PreAuthorize(EDIT)
    @Audited(action = "UPDATE", module = "NURSING", targetType = "ASSESSMENT")
    public ApiResult<AssessVO> update(@PathVariable Long id, @RequestBody AssessForm f) { return ApiResult.ok(service.update(id, f)); }

    @PostMapping("/assess/{id}/void")
    @PreAuthorize(EDIT)
    @Audited(action = "VOID", module = "NURSING", targetType = "ASSESSMENT")
    public ApiResult<AssessVO> voidIt(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(service.voidIt(id, b.reason())); }
}
