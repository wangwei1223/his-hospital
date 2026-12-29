package com.his.nursing;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.nursing.NursingService.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 护理文书：体温单、一般护理记录（录入 ipd:nursing；医生站、住院患者查询可查看）。 */
@RestController
@RequestMapping("/api/nursing")
public class NursingController {
    private static final String VIEW = "hasAnyAuthority('ipd:nursing','ipd:order','ipd:inpatients')";
    private static final String EDIT = "hasAuthority('ipd:nursing')";
    private final NursingService service;

    public NursingController(NursingService service) { this.service = service; }

    public record ReasonBody(String reason) {}

    @GetMapping("/admissions/{id}/vitals")
    @PreAuthorize(VIEW)
    public ApiResult<VitalChart> chart(@PathVariable Long id,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(service.chart(id, from, to));
    }

    @PostMapping("/admissions/{id}/vitals")
    @PreAuthorize(EDIT)
    @Audited(action = "CREATE", module = "NURSING", targetType = "VITAL")
    public ApiResult<VitalVO> createVital(@PathVariable Long id, @RequestBody VitalForm f) { return ApiResult.ok(service.createVital(id, f)); }

    @PutMapping("/vitals/{id}")
    @PreAuthorize(EDIT)
    @Audited(action = "UPDATE", module = "NURSING", targetType = "VITAL")
    public ApiResult<VitalVO> updateVital(@PathVariable Long id, @RequestBody VitalForm f) { return ApiResult.ok(service.updateVital(id, f)); }

    @DeleteMapping("/vitals/{id}")
    @PreAuthorize(EDIT)
    @Audited(action = "DELETE", module = "NURSING", targetType = "VITAL")
    public ApiResult<Void> deleteVital(@PathVariable Long id) { service.deleteVital(id); return ApiResult.ok(null); }

    @GetMapping("/wards/{wardId}/vitals")
    @PreAuthorize(EDIT)
    public ApiResult<List<WardRow>> wardSheet(@PathVariable Long wardId,
                                              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime measureAt) {
        return ApiResult.ok(service.wardSheet(wardId, measureAt));
    }

    @PostMapping("/vitals/batch")
    @PreAuthorize(EDIT)
    @Audited(action = "CREATE", module = "NURSING", targetType = "VITAL")
    public ApiResult<Integer> batch(@RequestBody BatchForm f) { return ApiResult.ok(service.batch(f)); }

    @GetMapping("/admissions/{id}/records")
    @PreAuthorize(VIEW)
    public ApiResult<List<RecordVO>> records(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean includeVoided) {
        return ApiResult.ok(service.records(id, includeVoided));
    }

    @PostMapping("/admissions/{id}/records")
    @PreAuthorize(EDIT)
    @Audited(action = "CREATE", module = "NURSING", targetType = "NURSING_RECORD")
    public ApiResult<RecordVO> createRecord(@PathVariable Long id, @RequestBody RecordForm f) { return ApiResult.ok(service.createRecord(id, f)); }

    @PutMapping("/records/{id}")
    @PreAuthorize(EDIT)
    @Audited(action = "UPDATE", module = "NURSING", targetType = "NURSING_RECORD")
    public ApiResult<RecordVO> updateRecord(@PathVariable Long id, @RequestBody RecordForm f) { return ApiResult.ok(service.updateRecord(id, f)); }

    @PostMapping("/records/{id}/void")
    @PreAuthorize(EDIT)
    @Audited(action = "VOID", module = "NURSING", targetType = "NURSING_RECORD")
    public ApiResult<RecordVO> voidRecord(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(service.voidRecord(id, b.reason())); }
}
