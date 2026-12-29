package com.his.exam;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** 检查检验：标本采集、报告查询、接口对账（OPD-09、EXM-01/03/05）。 */
@RestController
@RequestMapping("/api/exam")
public class ExamController {
    private final CollectService collect;
    private final ReportService reports;
    private final ExamDispatcher dispatcher;

    public ExamController(CollectService collect, ReportService reports, ExamDispatcher dispatcher) {
        this.collect = collect; this.reports = reports; this.dispatcher = dispatcher;
    }

    public record IdsForm(List<Long> orderIds) {}

    // ---------------- 标本采集
    @GetMapping("/collect/queue")
    @PreAuthorize("hasAuthority('exam:collect')")
    public ApiResult<List<ExamViews.OrderRow>> queue(@RequestParam(defaultValue = "PENDING") String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResult.ok(collect.queue(status, keyword, date));
    }

    @PostMapping("/collect/labels")
    @PreAuthorize("hasAuthority('exam:collect')")
    @Audited(action = "SPECIMEN_LABEL", module = "EXAM", targetType = "EXAM_ORDER")
    public ApiResult<List<CollectService.LabelVO>> labels(@RequestBody IdsForm f) { return ApiResult.ok(collect.labels(f.orderIds())); }

    /** 确认采集后立即送检（发送 LIS）；发送失败的由定时任务重发。 */
    @PostMapping("/collect")
    @PreAuthorize("hasAuthority('exam:collect')")
    @Audited(action = "COLLECT_SPECIMEN", module = "EXAM", targetType = "EXAM_ORDER")
    public ApiResult<List<ExamViews.OrderRow>> collect(@RequestBody IdsForm f) {
        List<Long> ids = collect.collect(f.orderIds());
        ids.forEach(dispatcher::send);
        return ApiResult.ok(ids.stream().map(id -> reports.row(id)).toList());
    }

    // ---------------- 报告
    @GetMapping("/reports")
    @PreAuthorize("hasAuthority('exam:report')")
    public ApiResult<PageResult<ExamViews.OrderRow>> page(PageQuery q, @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status, @RequestParam(required = false) String requestType,
            @RequestParam(required = false) String flag,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(reports.page(q, keyword, status, requestType, flag, from, to));
    }

    @GetMapping("/orders/{id}")
    @PreAuthorize("hasAnyAuthority('exam:report','opd:clinic','ipd:order','ipd:exec','ipd:verify')")
    public ApiResult<ExamViews.Detail> detail(@PathVariable Long id, @RequestParam(required = false) Long visitId,
                                              @RequestParam(required = false) Long admissionId) {
        return ApiResult.ok(reports.detail(id, visitId, admissionId));
    }

    // ---------------- 接口对账
    @GetMapping("/recon")
    @PreAuthorize("hasAuthority('exam:recon')")
    public ApiResult<ReportService.Recon> recon(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResult.ok(reports.recon(date));
    }

    @PostMapping("/orders/{id}/refetch")
    @PreAuthorize("hasAuthority('exam:recon')")
    @Audited(action = "REFETCH_REPORT", module = "EXAM", targetType = "EXAM_ORDER")
    public ApiResult<ExamViews.Detail> refetch(@PathVariable Long id) { return ApiResult.ok(reports.refetch(id)); }

    @PostMapping("/orders/{id}/resend")
    @PreAuthorize("hasAuthority('exam:recon')")
    @Audited(action = "RESEND_EXAM", module = "EXAM", targetType = "EXAM_ORDER")
    public ApiResult<ExamViews.Detail> resend(@PathVariable Long id) { return ApiResult.ok(reports.resend(id)); }
}
