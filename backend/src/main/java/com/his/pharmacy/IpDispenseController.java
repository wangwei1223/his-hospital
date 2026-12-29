package com.his.pharmacy;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.pharmacy.IpDispenseService.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** 住院药房：病区领药 / 退药申请（/api/ipd/drug-req），药房发药 / 退药确认（/api/pharmacy/ipd-dispense）。 */
@RestController
public class IpDispenseController {
    private static final String WARD = "hasAuthority('ipd:drugreq')";
    private static final String PHARM = "hasAuthority('pharmacy:ipdisp')";
    private static final String EITHER = "hasAnyAuthority('ipd:drugreq','pharmacy:ipdisp')";

    private final IpDispenseService svc;

    public IpDispenseController(IpDispenseService svc) { this.svc = svc; }

    public record ReasonBody(String reason) {}
    public record DispenseBody(List<Long> shortItemIds) {}

    // ------------------------------------------------------------------ 病区

    @GetMapping("/api/ipd/drug-req/preview")
    @PreAuthorize(WARD)
    public ApiResult<List<ItemVO>> preview(@RequestParam Long wardId, @RequestParam String kind,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate planDate) {
        return ApiResult.ok(svc.preview(wardId, kind, planDate));
    }

    @PostMapping("/api/ipd/drug-req")
    @PreAuthorize(WARD)
    @Audited(action = "CREATE", module = "IPD", targetType = "DRUG_REQ")
    public ApiResult<List<ReqVO>> submit(@RequestBody SubmitForm f) { return ApiResult.ok(svc.submit(f)); }

    @GetMapping("/api/ipd/drug-req")
    @PreAuthorize(WARD)
    public ApiResult<List<ReqVO>> wardReqs(@RequestParam Long wardId,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                           @RequestParam(required = false) String status) {
        return ApiResult.ok(svc.wardReqs(wardId, from, to, status));
    }

    @PostMapping("/api/ipd/drug-req/{id}/cancel")
    @PreAuthorize(WARD)
    @Audited(action = "CANCEL", module = "IPD", targetType = "DRUG_REQ")
    public ApiResult<ReqVO> cancel(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(svc.cancel(id, b.reason())); }

    @GetMapping("/api/ipd/drug-req/returnable")
    @PreAuthorize(WARD)
    public ApiResult<List<ReturnableVO>> returnable(@RequestParam Long wardId) { return ApiResult.ok(svc.returnable(wardId)); }

    @PostMapping("/api/ipd/drug-req/returns")
    @PreAuthorize(WARD)
    @Audited(action = "CREATE", module = "IPD", targetType = "DRUG_RETURN")
    public ApiResult<List<ReturnVO>> submitReturn(@RequestBody ReturnForm f) { return ApiResult.ok(svc.submitReturn(f)); }

    @GetMapping("/api/ipd/drug-req/returns")
    @PreAuthorize(WARD)
    public ApiResult<List<ReturnVO>> wardReturns(@RequestParam Long wardId,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                 @RequestParam(required = false) String status) {
        return ApiResult.ok(svc.wardReturns(wardId, from, to, status));
    }

    @PostMapping("/api/ipd/drug-req/returns/{id}/cancel")
    @PreAuthorize(WARD)
    @Audited(action = "CANCEL", module = "IPD", targetType = "DRUG_RETURN")
    public ApiResult<ReturnVO> cancelReturn(@PathVariable Long id) { return ApiResult.ok(svc.cancelReturn(id)); }

    // ------------------------------------------------------------------ 双方可看的明细

    @GetMapping("/api/ipd/drug-req/{id}")
    @PreAuthorize(EITHER)
    public ApiResult<ReqDetail> detail(@PathVariable Long id) { return ApiResult.ok(svc.detail(id)); }

    @GetMapping("/api/ipd/drug-req/returns/{id}")
    @PreAuthorize(EITHER)
    public ApiResult<ReturnDetail> returnDetail(@PathVariable Long id) { return ApiResult.ok(svc.returnDetail(id)); }

    // ------------------------------------------------------------------ 药房

    @GetMapping("/api/pharmacy/ipd-dispense")
    @PreAuthorize(PHARM)
    public ApiResult<List<ReqVO>> pharmacyReqs(@RequestParam Long pharmacyId,
                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                               @RequestParam(required = false) String status) {
        return ApiResult.ok(svc.pharmacyReqs(pharmacyId, from, to, status));
    }

    @PostMapping("/api/pharmacy/ipd-dispense/{id}/dispense")
    @PreAuthorize(PHARM)
    @Audited(action = "DISPENSE", module = "PHARMACY", targetType = "DRUG_REQ")
    public ApiResult<ReqDetail> dispense(@PathVariable Long id, @RequestBody(required = false) DispenseBody b) {
        return ApiResult.ok(svc.dispense(id, b == null ? null : b.shortItemIds()));
    }

    @GetMapping("/api/pharmacy/ipd-returns")
    @PreAuthorize(PHARM)
    public ApiResult<List<ReturnVO>> pharmacyReturns(@RequestParam Long pharmacyId,
                                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                     @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                     @RequestParam(required = false) String status) {
        return ApiResult.ok(svc.pharmacyReturns(pharmacyId, from, to, status));
    }

    @PostMapping("/api/pharmacy/ipd-returns/{id}/confirm")
    @PreAuthorize(PHARM)
    @Audited(action = "RETURN_DRUG", module = "PHARMACY", targetType = "DRUG_RETURN")
    public ApiResult<ReturnDetail> confirmReturn(@PathVariable Long id) { return ApiResult.ok(svc.confirmReturn(id)); }

    @PostMapping("/api/pharmacy/ipd-returns/{id}/reject")
    @PreAuthorize(PHARM)
    @Audited(action = "REJECT", module = "PHARMACY", targetType = "DRUG_RETURN")
    public ApiResult<ReturnVO> rejectReturn(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(svc.rejectReturn(id, b.reason())); }
}
