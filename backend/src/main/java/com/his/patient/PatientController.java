package com.his.patient;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.patient.PatientDtos.*;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/patients")
@PreAuthorize("hasAuthority('patient:list')")
public class PatientController {
    private final PatientService service;
    private final PatientHealthService health;
    public PatientController(PatientService service, PatientHealthService health) { this.service = service; this.health = health; }

    @GetMapping
    public ApiResult<PageResult<PatientVO>> search(PageQuery q, @RequestParam(required = false) String keyword) {
        return ApiResult.ok(service.search(q, keyword));
    }

    @GetMapping("/{id}")
    public ApiResult<PatientDetail> detail(@PathVariable Long id) { return ApiResult.ok(service.detail(id)); }

    @GetMapping("/{id}/sensitive")
    @PreAuthorize("hasAuthority('patient:sensitive')")
    public ApiResult<SensitiveVO> sensitive(@PathVariable Long id) { return ApiResult.ok(service.sensitive(id)); }

    @PostMapping("/duplicates")
    public ApiResult<List<DuplicateCandidate>> duplicates(@RequestBody DuplicateCheck c,
                                                          @RequestParam(required = false) Long excludeId) {
        return ApiResult.ok(service.findDuplicates(c, excludeId));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('patient:edit')")
    @Audited(action = "CREATE", module = "PATIENT", targetType = "PATIENT")
    public ApiResult<PatientVO> create(@Valid @RequestBody PatientForm f) { return ApiResult.ok(service.create(f)); }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('patient:edit')")
    @Audited(action = "UPDATE", module = "PATIENT", targetType = "PATIENT")
    public ApiResult<PatientVO> update(@PathVariable Long id, @Valid @RequestBody PatientForm f) {
        return ApiResult.ok(service.update(id, f));
    }

    @GetMapping("/{id}/changes")
    public ApiResult<List<PatientChangeLog>> changes(@PathVariable Long id) { return ApiResult.ok(service.changeLog(id)); }

    @PostMapping("/{id}/allergies")
    @PreAuthorize("hasAuthority('patient:edit')")
    @Audited(action = "ADD_ALLERGY", module = "PATIENT", targetType = "PATIENT")
    public ApiResult<Allergy> addAllergy(@PathVariable Long id, @Valid @RequestBody AllergyForm f) {
        return ApiResult.ok(service.addAllergy(id, f));
    }

    @DeleteMapping("/{id}/allergies/{allergyId}")
    @PreAuthorize("hasAuthority('patient:edit')")
    @Audited(action = "VOID_ALLERGY", module = "PATIENT", targetType = "PATIENT")
    public ApiResult<Void> voidAllergy(@PathVariable Long id, @PathVariable Long allergyId) {
        service.voidAllergy(id, allergyId);
        return ApiResult.ok();
    }

    @PutMapping("/{id}/allergy-status")
    @PreAuthorize("hasAuthority('patient:edit')")
    @Audited(action = "ALLERGY_STATUS", module = "PATIENT", targetType = "PATIENT")
    public ApiResult<PatientVO> allergyStatus(@PathVariable Long id, @Valid @RequestBody AllergyStatusForm f) {
        return ApiResult.ok(service.setAllergyStatus(id, f.status()));
    }

    // ---------- 病史（隐私信息，单独授权） ----------
    @GetMapping("/{id}/health")
    @PreAuthorize("hasAuthority('patient:history')")
    @Audited(action = "VIEW_HISTORY", module = "PATIENT", targetType = "PATIENT")
    public ApiResult<HealthVO> health(@PathVariable Long id) { return ApiResult.ok(health.get(id)); }

    @PostMapping("/{id}/history")
    @PreAuthorize("hasAuthority('patient:history:edit')")
    @Audited(action = "ADD_HISTORY", module = "PATIENT", targetType = "PATIENT")
    public ApiResult<PatientHistory> addHistory(@PathVariable Long id, @RequestBody HistoryForm f) { return ApiResult.ok(health.add(id, f)); }

    @PutMapping("/{id}/history/{hid}")
    @PreAuthorize("hasAuthority('patient:history:edit')")
    @Audited(action = "UPDATE_HISTORY", module = "PATIENT", targetType = "PATIENT")
    public ApiResult<PatientHistory> updateHistory(@PathVariable Long id, @PathVariable Long hid, @RequestBody HistoryForm f) {
        return ApiResult.ok(health.update(id, hid, f));
    }

    @DeleteMapping("/{id}/history/{hid}")
    @PreAuthorize("hasAuthority('patient:history:edit')")
    @Audited(action = "VOID_HISTORY", module = "PATIENT", targetType = "PATIENT")
    public ApiResult<Void> voidHistory(@PathVariable Long id, @PathVariable Long hid) {
        health.remove(id, hid);
        return ApiResult.ok();
    }

    @PutMapping("/{id}/history-denied")
    @PreAuthorize("hasAuthority('patient:history:edit')")
    @Audited(action = "DENY_HISTORY", module = "PATIENT", targetType = "PATIENT")
    public ApiResult<HealthVO> deny(@PathVariable Long id, @RequestBody DeniedForm f) { return ApiResult.ok(health.deny(id, f)); }

    @PutMapping("/{id}/health-profile")
    @PreAuthorize("hasAuthority('patient:history:edit')")
    @Audited(action = "UPDATE_HISTORY", module = "PATIENT", targetType = "PATIENT")
    public ApiResult<HealthVO> saveProfile(@PathVariable Long id, @RequestBody ProfileForm f) { return ApiResult.ok(health.saveProfile(id, f)); }

    @PostMapping("/merge")
    @PreAuthorize("hasAuthority('patient:merge')")
    @Audited(action = "MERGE", module = "PATIENT", targetType = "PATIENT")
    public ApiResult<Void> merge(@Valid @RequestBody MergeForm f) {
        service.merge(f.keepId(), f.mergeId(), f.reason());
        return ApiResult.ok();
    }
}
