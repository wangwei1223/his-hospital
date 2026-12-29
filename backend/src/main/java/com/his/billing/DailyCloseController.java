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

/** 收费日结：预览、交账、查询；财务确认。 */
@RestController
@RequestMapping("/api/billing/daily-close")
@PreAuthorize("hasAuthority('billing:close')")
public class DailyCloseController {
    private final DailyCloseService service;

    public DailyCloseController(DailyCloseService service) { this.service = service; }

    public record ConfirmForm(String remark) {}

    private static boolean all() {
        var u = CurrentUser.get();
        return u.has("billing:close:confirm") || u.has("billing:settlement:all");
    }

    @GetMapping("/preview")
    public ApiResult<DailyCloseService.Summary> preview() { return ApiResult.ok(service.preview()); }

    @PostMapping
    @Audited(action = "DAILY_CLOSE", module = "BILLING", targetType = "DAILY_CLOSE")
    public ApiResult<DailyCloseService.CloseVO> submit(@RequestBody DailyCloseService.SubmitForm f) { return ApiResult.ok(service.submit(f)); }

    @GetMapping
    public ApiResult<PageResult<DailyCloseService.CloseVO>> page(PageQuery q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String status) {
        return ApiResult.ok(service.page(q, from, to, status, all()));
    }

    @GetMapping("/{id}")
    public ApiResult<DailyCloseService.CloseVO> get(@PathVariable Long id) { return ApiResult.ok(service.view(id, all())); }

    @PostMapping("/{id}/confirm")
    @PreAuthorize("hasAuthority('billing:close:confirm')")
    @Audited(action = "CONFIRM_CLOSE", module = "BILLING", targetType = "DAILY_CLOSE")
    public ApiResult<DailyCloseService.CloseVO> confirm(@PathVariable Long id, @RequestBody(required = false) ConfirmForm f) {
        return ApiResult.ok(service.confirm(id, f == null ? null : f.remark()));
    }
}
