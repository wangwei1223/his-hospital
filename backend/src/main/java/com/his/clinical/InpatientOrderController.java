package com.his.clinical;

import com.his.audit.Audited;
import com.his.clinical.InpatientOrderService.*;
import com.his.common.api.ApiResult;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 住院医嘱：医生开立 / 下达 / 停止 / 作废（ipd:order），护士校对（ipd:verify）。药师审核在药房模块。 */
@RestController
@RequestMapping("/api/ipd")
public class InpatientOrderController {
    private static final String VIEW = "hasAnyAuthority('ipd:order','ipd:verify','ipd:inpatients')";
    private final InpatientOrderService service;

    public InpatientOrderController(InpatientOrderService service) { this.service = service; }

    public record IdsBody(List<Long> ids) {}
    public record ReasonBody(String reason) {}

    @GetMapping("/admissions/{id}/orders")
    @PreAuthorize(VIEW)
    public ApiResult<List<OrderVO>> list(@PathVariable Long id, @RequestParam(defaultValue = "ACTIVE") String view) {
        return ApiResult.ok(service.list(id, view));
    }

    @GetMapping("/orders/{id}/logs")
    @PreAuthorize(VIEW)
    public ApiResult<List<LogVO>> logs(@PathVariable Long id) { return ApiResult.ok(service.logs(id)); }

    @GetMapping("/order-items")
    @PreAuthorize("hasAuthority('ipd:order')")
    public ApiResult<List<ItemOption>> items(@RequestParam String category, @RequestParam(required = false) String keyword) {
        return ApiResult.ok(service.itemOptions(category, keyword));
    }

    @PostMapping("/admissions/{id}/orders")
    @PreAuthorize("hasAuthority('ipd:order')")
    @Audited(action = "CREATE", module = "IPD", targetType = "ORDER")
    public ApiResult<List<OrderVO>> create(@PathVariable Long id, @RequestBody List<OrderForm> forms) {
        return ApiResult.ok(service.create(id, forms));
    }

    @PutMapping("/orders/{id}")
    @PreAuthorize("hasAuthority('ipd:order')")
    @Audited(action = "UPDATE", module = "IPD", targetType = "ORDER")
    public ApiResult<OrderVO> update(@PathVariable Long id, @RequestBody OrderForm f) { return ApiResult.ok(service.update(id, f)); }

    @DeleteMapping("/orders/{id}")
    @PreAuthorize("hasAuthority('ipd:order')")
    @Audited(action = "DELETE", module = "IPD", targetType = "ORDER")
    public ApiResult<Void> delete(@PathVariable Long id) { service.deleteDraft(id); return ApiResult.ok(null); }

    @PostMapping("/admissions/{id}/orders/check")
    @PreAuthorize("hasAuthority('ipd:order')")
    public ApiResult<CheckResult> check(@PathVariable Long id, @RequestBody IdsBody b) { return ApiResult.ok(service.check(id, b.ids())); }

    @PostMapping("/admissions/{id}/orders/submit")
    @PreAuthorize("hasAuthority('ipd:order')")
    @Audited(action = "SUBMIT_ORDER", module = "IPD", targetType = "ORDER")
    public ApiResult<SubmitResult> submit(@PathVariable Long id, @RequestBody SubmitForm f) { return ApiResult.ok(service.submit(id, f)); }

    @PostMapping("/orders/{id}/stop")
    @PreAuthorize("hasAuthority('ipd:order')")
    @Audited(action = "STOP_ORDER", module = "IPD", targetType = "ORDER")
    public ApiResult<List<OrderVO>> stop(@PathVariable Long id, @RequestBody(required = false) StopForm f) { return ApiResult.ok(service.stop(id, f)); }

    @PostMapping("/orders/{id}/cancel")
    @PreAuthorize("hasAuthority('ipd:order')")
    @Audited(action = "CANCEL", module = "IPD", targetType = "ORDER")
    public ApiResult<List<OrderVO>> cancel(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(service.cancel(id, b.reason())); }

    // ------------------------------------------------------------------ 护士校对

    @GetMapping("/verify")
    @PreAuthorize("hasAuthority('ipd:verify')")
    public ApiResult<List<PatientOrders>> verifyQueue(@RequestParam Long wardId) { return ApiResult.ok(service.verifyQueue(wardId)); }

    @PostMapping("/verify")
    @PreAuthorize("hasAuthority('ipd:verify')")
    @Audited(action = "VERIFY_ORDER", module = "IPD", targetType = "ORDER")
    public ApiResult<List<OrderVO>> verify(@RequestBody IdsBody b) { return ApiResult.ok(service.verify(b.ids())); }

    @PostMapping("/verify/reject")
    @PreAuthorize("hasAuthority('ipd:verify')")
    @Audited(action = "REJECT_ORDER", module = "IPD", targetType = "ORDER")
    public ApiResult<List<OrderVO>> reject(@RequestBody IdsForm f) { return ApiResult.ok(service.reject(f)); }

    @PostMapping("/verify/stop")
    @PreAuthorize("hasAuthority('ipd:verify')")
    @Audited(action = "VERIFY_STOP", module = "IPD", targetType = "ORDER")
    public ApiResult<List<OrderVO>> verifyStop(@RequestBody IdsBody b) { return ApiResult.ok(service.verifyStop(b.ids())); }
}
