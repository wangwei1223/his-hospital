package com.his.clinical;

import com.his.audit.Audited;
import com.his.clinical.InpatientExecService.*;
import com.his.common.api.ApiResult;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** 医嘱执行（ipd:exec）：执行单、瓶贴 / 标本条码打印、扫码执行、手工执行、未执行、撤销。 */
@RestController
@RequestMapping("/api/ipd/exec")
public class InpatientExecController {
    private static final String EXEC = "hasAuthority('ipd:exec')";
    private final InpatientExecService service;

    public InpatientExecController(InpatientExecService service) { this.service = service; }

    public record IdsReasonBody(List<Long> ids, String reason) {}
    public record IdsBody(List<Long> ids) {}
    public record ScanBody(Long admissionId, String barcode) {}

    /** status：PENDING（当天及昨天未执行的）/ DONE / ALL；types 逗号分隔。admissionId 不为空时只看该患者（医生站、护理文书也可查看）。 */
    @GetMapping
    @PreAuthorize("hasAnyAuthority('ipd:exec','ipd:order','ipd:nursing')")
    public ApiResult<List<PatientExecs>> list(@RequestParam(required = false) Long wardId, @RequestParam(required = false) Long admissionId,
                                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                              @RequestParam(required = false) List<String> types,
                                              @RequestParam(defaultValue = "ALL") String status) {
        if (wardId == null && admissionId == null) throw new com.his.common.exception.BizException("ipe.wardRequired");
        return ApiResult.ok(service.list(wardId, admissionId, date, types, status));
    }

    @GetMapping("/wristband")
    @PreAuthorize(EXEC)
    public ApiResult<PatientExecs> wristband(@RequestParam String code) { return ApiResult.ok(service.byWristband(code)); }

    @PostMapping("/scan")
    @PreAuthorize(EXEC)
    @Audited(action = "EXECUTE", module = "IPD", targetType = "EXEC")
    public ApiResult<List<ExecVO>> scan(@RequestBody ScanBody b) { return ApiResult.ok(service.scan(b.admissionId(), b.barcode())); }

    @PostMapping("/done")
    @PreAuthorize(EXEC)
    @Audited(action = "EXECUTE", module = "IPD", targetType = "EXEC")
    public ApiResult<List<ExecVO>> done(@RequestBody IdsReasonBody b) { return ApiResult.ok(service.done(b.ids(), b.reason())); }

    @PostMapping("/skip")
    @PreAuthorize(EXEC)
    @Audited(action = "SKIP_EXEC", module = "IPD", targetType = "EXEC")
    public ApiResult<List<ExecVO>> skip(@RequestBody IdsReasonBody b) { return ApiResult.ok(service.skip(b.ids(), b.reason())); }

    @PostMapping("/undo")
    @PreAuthorize(EXEC)
    @Audited(action = "UNDO_EXEC", module = "IPD", targetType = "EXEC")
    public ApiResult<List<ExecVO>> undo(@RequestBody IdsReasonBody b) { return ApiResult.ok(service.undo(b.ids(), b.reason())); }

    @PostMapping("/prn/{orderId}")
    @PreAuthorize(EXEC)
    @Audited(action = "CREATE", module = "IPD", targetType = "EXEC")
    public ApiResult<ExecVO> prn(@PathVariable Long orderId) { return ApiResult.ok(service.prn(orderId)); }

    @PostMapping("/labels")
    @PreAuthorize(EXEC)
    @Audited(action = "PRINT", module = "IPD", targetType = "EXEC")
    public ApiResult<Labels> labels(@RequestBody IdsBody b) { return ApiResult.ok(service.labels(b.ids())); }
}
