package com.his.ops;

import com.his.common.api.ApiResult;
import com.his.common.i18n.Messages;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import com.his.audit.Audited;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

/** 运营管理（OPS）：财务核算、经营报表（只读）；成本核算、绩效（计算、录入、锁定）。 */
@RestController
public class OpsController {
    private final FinanceReportService finance;
    private final FinanceExport export;
    private final BizReportService report;
    private final BizReportExport reportExport;
    private final CostService cost;
    private final CostExport costExport;
    private final PerfService perf;
    private final PerfExport perfExport;
    private final Messages messages;

    public OpsController(FinanceReportService finance, FinanceExport export, BizReportService report, BizReportExport reportExport, CostService cost,
                         CostExport costExport, PerfService perf, PerfExport perfExport, Messages messages) {
        this.finance = finance; this.export = export; this.report = report; this.reportExport = reportExport; this.cost = cost; this.costExport = costExport;
        this.perf = perf; this.perfExport = perfExport; this.messages = messages;
    }

    static ResponseEntity<byte[]> xlsx(byte[] body, String fileName) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(body);
    }

    private String file(String key, Object... args) { return messages.get(key, args) + ".xlsx"; }

    @GetMapping("/api/ops/finance/income")
    @PreAuthorize("hasAuthority('ops:finance')")
    public ApiResult<FinanceReportService.IncomeReport> income(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                               @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                               @RequestParam(defaultValue = "ORDER_DEPT") String dim,
                                                               @RequestParam(defaultValue = "ALL") String kind) {
        return ApiResult.ok(finance.income(from, to, dim, kind));
    }

    @GetMapping("/api/ops/finance/income/export")
    @PreAuthorize("hasAuthority('ops:finance')")
    public ResponseEntity<byte[]> incomeExport(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                               @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                               @RequestParam(defaultValue = "ORDER_DEPT") String dim,
                                               @RequestParam(defaultValue = "ALL") String kind) {
        FinanceReportService.IncomeReport r = finance.income(from, to, dim, kind);
        return xlsx(export.income(r), file("ops.x.incomeFile", from, to));
    }

    @GetMapping("/api/ops/finance/matrix")
    @PreAuthorize("hasAuthority('ops:finance')")
    public ApiResult<FinanceReportService.Matrix> matrix(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                         @RequestParam(defaultValue = "ORDER_DEPT") String deptDim,
                                                         @RequestParam(defaultValue = "ALL") String kind) {
        return ApiResult.ok(finance.matrix(from, to, deptDim, kind));
    }

    @GetMapping("/api/ops/finance/matrix/export")
    @PreAuthorize("hasAuthority('ops:finance')")
    public ResponseEntity<byte[]> matrixExport(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                               @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                               @RequestParam(defaultValue = "ORDER_DEPT") String deptDim,
                                               @RequestParam(defaultValue = "ALL") String kind) {
        return xlsx(export.matrix(finance.matrix(from, to, deptDim, kind)), file("ops.x.matrixFile", from, to));
    }

    @GetMapping("/api/ops/finance/daily")
    @PreAuthorize("hasAuthority('ops:finance')")
    public ApiResult<FinanceReportService.DailyReport> daily(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResult.ok(finance.daily(date));
    }

    @GetMapping("/api/ops/finance/daily/export")
    @PreAuthorize("hasAuthority('ops:finance')")
    public ResponseEntity<byte[]> dailyExport(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return xlsx(export.daily(finance.daily(date)), file("ops.x.dailyFile", date));
    }

    @GetMapping("/api/ops/finance/monthly")
    @PreAuthorize("hasAuthority('ops:finance')")
    public ApiResult<FinanceReportService.MonthlyReport> monthly(@RequestParam String month) {
        return ApiResult.ok(finance.monthly(month));
    }

    @GetMapping("/api/ops/finance/monthly/export")
    @PreAuthorize("hasAuthority('ops:finance')")
    public ResponseEntity<byte[]> monthlyExport(@RequestParam String month) {
        FinanceReportService.MonthlyReport m = finance.monthly(month);
        return xlsx(export.monthly(m), file("ops.x.monthlyFile", m.month()));
    }

    @GetMapping("/api/ops/finance/closes")
    @PreAuthorize("hasAuthority('ops:finance')")
    public ApiResult<FinanceReportService.CloseReport> closes(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(finance.closes(from, to));
    }

    @GetMapping("/api/ops/finance/closes/export")
    @PreAuthorize("hasAuthority('ops:finance')")
    public ResponseEntity<byte[]> closesExport(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                               @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return xlsx(export.closes(finance.closes(from, to)), file("ops.x.closeFile", from, to));
    }

    // ================================================================ 经营报表（OPS-05）

    @GetMapping("/api/ops/report/overview")
    @PreAuthorize("hasAuthority('ops:report')")
    public ApiResult<BizReportService.Overview> overview(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(report.overview(from, to));
    }

    @GetMapping("/api/ops/report/overview/export")
    @PreAuthorize("hasAuthority('ops:report')")
    public ResponseEntity<byte[]> overviewExport(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                 @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return xlsx(reportExport.overview(report.overview(from, to)), file("ops.x.reportFile", from, to));
    }

    // ================================================================ 成本核算（OPS-02）

    public record UnlockForm(String reason) {}

    @GetMapping("/api/ops/cost/report")
    @PreAuthorize("hasAuthority('ops:cost')")
    public ApiResult<CostService.Report> costReport(@RequestParam String period) { return ApiResult.ok(cost.report(period)); }

    @GetMapping("/api/ops/cost/report/export")
    @PreAuthorize("hasAuthority('ops:cost')")
    public ResponseEntity<byte[]> costExport(@RequestParam String period) {
        CostService.Report r = cost.report(period);
        return xlsx(costExport.report(r), file("ops.c.x.file", r.period()));
    }

    @GetMapping("/api/ops/cost/depts")
    @PreAuthorize("hasAnyAuthority('ops:cost', 'ops:perf')")
    public ApiResult<List<CostService.DeptOption>> costDepts() { return ApiResult.ok(cost.deptOptions()); }

    @PostMapping("/api/ops/cost/calc")
    @PreAuthorize("hasAuthority('ops:cost:edit')")
    @Audited(action = "CALC", module = "OPS", targetType = "OPS_COST_PERIOD")
    public ApiResult<CostService.Report> costCalc(@RequestParam String period) { return ApiResult.ok(cost.calc(period)); }

    @PostMapping("/api/ops/cost/lock")
    @PreAuthorize("hasAuthority('ops:cost:edit')")
    @Audited(action = "LOCK", module = "OPS", targetType = "OPS_COST_PERIOD")
    public ApiResult<CostService.PeriodVO> costLock(@RequestParam String period) { return ApiResult.ok(cost.lock(period)); }

    @PostMapping("/api/ops/cost/unlock")
    @PreAuthorize("hasAuthority('ops:cost:edit')")
    @Audited(action = "UNLOCK", module = "OPS", targetType = "OPS_COST_PERIOD")
    public ApiResult<CostService.PeriodVO> costUnlock(@RequestParam String period, @RequestBody UnlockForm f) {
        return ApiResult.ok(cost.unlock(period, f == null ? null : f.reason()));
    }

    @PostMapping("/api/ops/cost/manual")
    @PreAuthorize("hasAuthority('ops:cost:edit')")
    @Audited(action = "CREATE", module = "OPS", targetType = "OPS_COST_ITEM")
    public ApiResult<CostService.ItemVO> costAdd(@RequestBody CostService.ManualForm f) { return ApiResult.ok(cost.addManual(f)); }

    @PutMapping("/api/ops/cost/manual/{id}")
    @PreAuthorize("hasAuthority('ops:cost:edit')")
    @Audited(action = "UPDATE", module = "OPS", targetType = "OPS_COST_ITEM")
    public ApiResult<CostService.ItemVO> costUpdate(@PathVariable Long id, @RequestBody CostService.ManualForm f) { return ApiResult.ok(cost.updateManual(id, f)); }

    @DeleteMapping("/api/ops/cost/manual/{id}")
    @PreAuthorize("hasAuthority('ops:cost:edit')")
    @Audited(action = "DELETE", module = "OPS", targetType = "OPS_COST_ITEM")
    public ApiResult<Void> costDelete(@PathVariable Long id) { cost.deleteManual(id); return ApiResult.ok(null); }

    @PostMapping("/api/ops/cost/manual/copy")
    @PreAuthorize("hasAuthority('ops:cost:edit')")
    @Audited(action = "COPY", module = "OPS", targetType = "OPS_COST_ITEM")
    public ApiResult<List<CostService.ItemVO>> costCopy(@RequestParam String period, @RequestParam(required = false) String from) {
        return ApiResult.ok(cost.copyManual(period, from));
    }

    // ================================================================ 绩效（OPS-03）

    @GetMapping("/api/ops/perf/rules")
    @PreAuthorize("hasAuthority('ops:perf')")
    public ApiResult<List<PerfService.RuleVO>> perfRules() { return ApiResult.ok(perf.rules()); }

    @PostMapping("/api/ops/perf/rules")
    @PreAuthorize("hasAuthority('ops:perf:edit')")
    @Audited(action = "CREATE", module = "OPS", targetType = "OPS_PERF_RULE")
    public ApiResult<PerfService.RuleVO> perfRuleAdd(@RequestBody PerfService.RuleForm f) { return ApiResult.ok(perf.saveRule(null, f)); }

    @PutMapping("/api/ops/perf/rules/{id}")
    @PreAuthorize("hasAuthority('ops:perf:edit')")
    @Audited(action = "UPDATE", module = "OPS", targetType = "OPS_PERF_RULE")
    public ApiResult<PerfService.RuleVO> perfRuleUpdate(@PathVariable Long id, @RequestBody PerfService.RuleForm f) { return ApiResult.ok(perf.saveRule(id, f)); }

    @GetMapping("/api/ops/perf/staff")
    @PreAuthorize("hasAuthority('ops:perf:edit')")
    public ApiResult<List<PerfService.StaffOption>> perfStaff() { return ApiResult.ok(perf.staffOptions()); }

    @GetMapping("/api/ops/perf/sheet")
    @PreAuthorize("hasAuthority('ops:perf')")
    public ApiResult<PerfService.Sheet> perfSheet(@RequestParam String period) { return ApiResult.ok(perf.sheet(period)); }

    @GetMapping("/api/ops/perf/sheet/export")
    @PreAuthorize("hasAuthority('ops:perf')")
    public ResponseEntity<byte[]> perfExport(@RequestParam String period) {
        PerfService.Sheet s = perf.sheet(period);
        return xlsx(perfExport.sheet(s), file("ops.p.x.file", s.period()));
    }

    @PostMapping("/api/ops/perf/calc")
    @PreAuthorize("hasAuthority('ops:perf:edit')")
    @Audited(action = "CALC", module = "OPS", targetType = "OPS_PERF_PERIOD")
    public ApiResult<PerfService.Sheet> perfCalc(@RequestParam String period) { return ApiResult.ok(perf.calc(period)); }

    @PostMapping("/api/ops/perf/lock")
    @PreAuthorize("hasAuthority('ops:perf:edit')")
    @Audited(action = "LOCK", module = "OPS", targetType = "OPS_PERF_PERIOD")
    public ApiResult<PerfService.PeriodVO> perfLock(@RequestParam String period) { return ApiResult.ok(perf.lock(period)); }

    @PostMapping("/api/ops/perf/unlock")
    @PreAuthorize("hasAuthority('ops:perf:edit')")
    @Audited(action = "UNLOCK", module = "OPS", targetType = "OPS_PERF_PERIOD")
    public ApiResult<PerfService.PeriodVO> perfUnlock(@RequestParam String period, @RequestBody UnlockForm f) {
        return ApiResult.ok(perf.unlock(period, f == null ? null : f.reason()));
    }

    @PutMapping("/api/ops/perf/score")
    @PreAuthorize("hasAuthority('ops:perf:edit')")
    @Audited(action = "UPDATE", module = "OPS", targetType = "OPS_PERF_SCORE")
    public ApiResult<PerfService.Sheet> perfScore(@RequestBody PerfService.ScoreForm f) { return ApiResult.ok(perf.score(f)); }

    @PostMapping("/api/ops/perf/adjust")
    @PreAuthorize("hasAuthority('ops:perf:edit')")
    @Audited(action = "CREATE", module = "OPS", targetType = "OPS_PERF_ADJUST")
    public ApiResult<PerfService.AdjustVO> perfAdjustAdd(@RequestBody PerfService.AdjustForm f) { return ApiResult.ok(perf.addAdjust(f)); }

    @PutMapping("/api/ops/perf/adjust/{id}")
    @PreAuthorize("hasAuthority('ops:perf:edit')")
    @Audited(action = "UPDATE", module = "OPS", targetType = "OPS_PERF_ADJUST")
    public ApiResult<PerfService.AdjustVO> perfAdjustUpdate(@PathVariable Long id, @RequestBody PerfService.AdjustForm f) {
        return ApiResult.ok(perf.updateAdjust(id, f));
    }

    @DeleteMapping("/api/ops/perf/adjust/{id}")
    @PreAuthorize("hasAuthority('ops:perf:edit')")
    @Audited(action = "DELETE", module = "OPS", targetType = "OPS_PERF_ADJUST")
    public ApiResult<Void> perfAdjustDelete(@PathVariable Long id) { perf.deleteAdjust(id); return ApiResult.ok(null); }
}
