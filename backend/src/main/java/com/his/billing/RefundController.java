package com.his.billing;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.security.CurrentUser;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

/** 退费申请：收费员申请、财务审批、收费员办理退款。没有审批权限的只看自己申请的。 */
@RestController
@RequestMapping("/api/billing/refunds")
public class RefundController {
    private final RefundService service;

    public RefundController(RefundService service) { this.service = service; }

    public record ReviewForm(boolean ok, String comment) {}

    @GetMapping
    @PreAuthorize("hasAuthority('billing:refund')")
    public ApiResult<PageResult<RefundService.RequestVO>> page(PageQuery q, @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(service.page(q, status, from, to, !CurrentUser.get().has("billing:refund:approve")));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('billing:refund')")
    public ApiResult<RefundService.RequestVO> get(@PathVariable Long id) { return ApiResult.ok(service.view(id)); }

    @PostMapping
    @PreAuthorize("hasAuthority('billing:refund:apply')")
    @Audited(action = "REFUND_APPLY", module = "BILLING", targetType = "REFUND_REQUEST")
    public ApiResult<RefundService.RequestVO> apply(@RequestBody RefundService.ApplyForm f) { return ApiResult.ok(service.apply(f)); }

    @PostMapping("/{id}/review")
    @PreAuthorize("hasAuthority('billing:refund:approve')")
    @Audited(action = "REFUND_REVIEW", module = "BILLING", targetType = "REFUND_REQUEST")
    public ApiResult<RefundService.RequestVO> review(@PathVariable Long id, @RequestBody ReviewForm f) {
        return ApiResult.ok(service.approve(id, f.ok(), f.comment()));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('billing:refund:apply')")
    @Audited(action = "REFUND_CANCEL", module = "BILLING", targetType = "REFUND_REQUEST")
    public ApiResult<RefundService.RequestVO> cancel(@PathVariable Long id) { return ApiResult.ok(service.cancel(id)); }

    @PostMapping("/{id}/execute")
    @PreAuthorize("hasAuthority('billing:refund:apply')")
    @Audited(action = "REFUND_EXECUTE", module = "BILLING", targetType = "REFUND_REQUEST")
    public ApiResult<RefundService.RequestVO> execute(@PathVariable Long id) { return ApiResult.ok(service.execute(id)); }
}
