package com.his.ipd;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.ipd.AdmissionService.AdmissionVO;
import com.his.ipd.WardFeeService.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** 住院费用：费用查询、病区补记账、冲账、一日清单、按日计费。 */
@RestController
@RequestMapping("/api/ipd/fees")
public class WardFeeController {
    private static final String VIEW = "hasAnyAuthority('ipd:fees','ipd:charge')";
    private static final String EDIT = "hasAuthority('ipd:charge')";

    private final WardFeeService fees;

    public WardFeeController(WardFeeService fees) {
        this.fees = fees;
    }

    public record ListForm(Long wardId, List<Long> admissionIds, LocalDate date) {}

    @GetMapping("/patients")
    @PreAuthorize(EDIT)
    public ApiResult<List<AdmissionVO>> patients(@RequestParam Long wardId) { return ApiResult.ok(fees.patients(wardId)); }

    @GetMapping("/{admissionId}")
    @PreAuthorize(VIEW)
    public ApiResult<FeeDetail> detail(@PathVariable Long admissionId,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                       @RequestParam(required = false) String category) {
        return ApiResult.ok(fees.detail(admissionId, from, to, category));
    }

    @GetMapping("/items")
    @PreAuthorize(EDIT)
    public ApiResult<List<ItemOption>> items(@RequestParam(required = false) String keyword) { return ApiResult.ok(fees.items(keyword)); }

    @PostMapping("/{admissionId}/add")
    @PreAuthorize(EDIT)
    @Audited(action = "CREATE", module = "IPD", targetType = "CHARGE")
    public ApiResult<List<FeeRow>> add(@PathVariable Long admissionId, @RequestBody AddForm f) { return ApiResult.ok(fees.add(admissionId, f)); }

    @PostMapping("/{admissionId}/reverse")
    @PreAuthorize(EDIT)
    @Audited(action = "REVERSE", module = "IPD", targetType = "CHARGE")
    public ApiResult<FeeRow> reverse(@PathVariable Long admissionId, @RequestBody ReverseForm f) { return ApiResult.ok(fees.reverse(admissionId, f)); }

    /** 一日清单数据（打印用）。指定患者，或病区全部患者；日期默认昨天。 */
    @PostMapping("/daily-list")
    @PreAuthorize(VIEW)
    @Audited(action = "PRINT", module = "IPD", targetType = "DAILY_LIST")
    public ApiResult<List<DailyList>> dailyList(@RequestBody ListForm f) {
        return ApiResult.ok(fees.dailyLists(f.wardId(), f.admissionIds(), f.date()));
    }

    /** 手工补计按日费用（定时任务每 30 分钟自动执行）。 */
    @PostMapping("/run-daily")
    @PreAuthorize(EDIT)
    @Audited(action = "RUN_BILLING", module = "IPD", targetType = "DAILY_BILLING")
    public ApiResult<DailyBillingService.RunResult> runDaily(@RequestParam(required = false) Long admissionId) {
        return ApiResult.ok(fees.runDaily(admissionId));
    }
}
