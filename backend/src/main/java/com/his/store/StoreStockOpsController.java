package com.his.store;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.report.StockLedger;
import com.his.store.StockCheckService.CheckVO;
import com.his.store.StockCheckService.CountForm;
import com.his.store.StockCheckService.CreateForm;
import com.his.store.StockCheckService.Detail;
import com.his.store.StoreEntities.Check;
import com.his.store.StorePlanService.PlanDetail;
import com.his.store.StorePlanService.PlanForm;
import com.his.store.StoreTransferController.ReasonBody;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 1E 第 4 步：批次盘点（药库 /api/store/checks、药房 /api/pharmacy/checks）、库存上下限、采购计划、库存预警、进销存、调价损益。 */
@RestController
public class StoreStockOpsController {
    private final StockCheckService checks;
    private final StorePlanService plans;
    private final StoreReportService reports;
    private final StorePriceAdjService priceAdj;

    public StoreStockOpsController(StockCheckService checks, StorePlanService plans, StoreReportService reports, StorePriceAdjService priceAdj) {
        this.checks = checks; this.plans = plans; this.reports = reports; this.priceAdj = priceAdj;
    }

    // ---------------------------------------------------------------- 药库盘点

    @GetMapping("/api/store/checks")
    @PreAuthorize("hasAuthority('store:check')")
    public ApiResult<PageResult<CheckVO>> storeChecks(PageQuery q, @RequestParam Long storeId, @RequestParam(required = false) String status,
                                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(checks.page(q, Check.STORE, storeId, status, from, to));
    }

    @GetMapping("/api/store/checks/{id}")
    @PreAuthorize("hasAuthority('store:check')")
    public ApiResult<Detail> storeCheck(@PathVariable Long id) { return ApiResult.ok(checks.detail(Check.STORE, id)); }

    @PostMapping("/api/store/checks")
    @PreAuthorize("hasAuthority('store:check:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "STORE_CHECK")
    public ApiResult<Detail> createStoreCheck(@RequestBody CreateForm f) { return ApiResult.ok(checks.create(Check.STORE, f)); }

    @PutMapping("/api/store/checks/{id}/counts")
    @PreAuthorize("hasAuthority('store:check:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "STORE_CHECK")
    public ApiResult<Detail> storeCounts(@PathVariable Long id, @RequestBody CountForm f) { return ApiResult.ok(checks.saveCounts(Check.STORE, id, f)); }

    @PostMapping("/api/store/checks/{id}/fill-book")
    @PreAuthorize("hasAuthority('store:check:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "STORE_CHECK")
    public ApiResult<Detail> storeFillBook(@PathVariable Long id) { return ApiResult.ok(checks.fillBook(Check.STORE, id)); }

    @PostMapping("/api/store/checks/{id}/submit")
    @PreAuthorize("hasAuthority('store:check:edit')")
    @Audited(action = "SUBMIT", module = "STORE", targetType = "STORE_CHECK")
    public ApiResult<Detail> submitStoreCheck(@PathVariable Long id) { return ApiResult.ok(checks.submit(Check.STORE, id)); }

    @PostMapping("/api/store/checks/{id}/withdraw")
    @PreAuthorize("hasAuthority('store:check:edit')")
    @Audited(action = "WITHDRAW", module = "STORE", targetType = "STORE_CHECK")
    public ApiResult<Detail> withdrawStoreCheck(@PathVariable Long id) { return ApiResult.ok(checks.withdraw(Check.STORE, id)); }

    @PostMapping("/api/store/checks/{id}/cancel")
    @PreAuthorize("hasAuthority('store:check:edit')")
    @Audited(action = "VOID", module = "STORE", targetType = "STORE_CHECK")
    public ApiResult<Detail> cancelStoreCheck(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(checks.cancel(Check.STORE, id, b.reason())); }

    @PostMapping("/api/store/checks/{id}/review")
    @PreAuthorize("hasAuthority('store:check:review')")
    @Audited(action = "REVIEW_DOC", module = "STORE", targetType = "STORE_CHECK")
    public ApiResult<Detail> reviewStoreCheck(@PathVariable Long id) { return ApiResult.ok(checks.review(Check.STORE, id)); }

    @PostMapping("/api/store/checks/{id}/reject")
    @PreAuthorize("hasAuthority('store:check:review')")
    @Audited(action = "REJECT", module = "STORE", targetType = "STORE_CHECK")
    public ApiResult<Detail> rejectStoreCheck(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(checks.reject(Check.STORE, id, b.reason())); }

    // ---------------------------------------------------------------- 药房盘点

    @GetMapping("/api/pharmacy/checks")
    @PreAuthorize("hasAuthority('pharmacy:check')")
    public ApiResult<PageResult<CheckVO>> pharmacyChecks(PageQuery q, @RequestParam Long pharmacyId, @RequestParam(required = false) String status,
                                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(checks.page(q, Check.PHARMACY, pharmacyId, status, from, to));
    }

    @GetMapping("/api/pharmacy/checks/{id}")
    @PreAuthorize("hasAuthority('pharmacy:check')")
    public ApiResult<Detail> pharmacyCheck(@PathVariable Long id) { return ApiResult.ok(checks.detail(Check.PHARMACY, id)); }

    @PostMapping("/api/pharmacy/checks")
    @PreAuthorize("hasAuthority('pharmacy:stock:check')")
    @Audited(action = "CREATE", module = "PHARMACY", targetType = "PHARMACY_CHECK")
    public ApiResult<Detail> createPharmacyCheck(@RequestBody CreateForm f) { return ApiResult.ok(checks.create(Check.PHARMACY, f)); }

    @PutMapping("/api/pharmacy/checks/{id}/counts")
    @PreAuthorize("hasAuthority('pharmacy:stock:check')")
    @Audited(action = "UPDATE", module = "PHARMACY", targetType = "PHARMACY_CHECK")
    public ApiResult<Detail> pharmacyCounts(@PathVariable Long id, @RequestBody CountForm f) { return ApiResult.ok(checks.saveCounts(Check.PHARMACY, id, f)); }

    @PostMapping("/api/pharmacy/checks/{id}/fill-book")
    @PreAuthorize("hasAuthority('pharmacy:stock:check')")
    @Audited(action = "UPDATE", module = "PHARMACY", targetType = "PHARMACY_CHECK")
    public ApiResult<Detail> pharmacyFillBook(@PathVariable Long id) { return ApiResult.ok(checks.fillBook(Check.PHARMACY, id)); }

    @PostMapping("/api/pharmacy/checks/{id}/submit")
    @PreAuthorize("hasAuthority('pharmacy:stock:check')")
    @Audited(action = "SUBMIT", module = "PHARMACY", targetType = "PHARMACY_CHECK")
    public ApiResult<Detail> submitPharmacyCheck(@PathVariable Long id) { return ApiResult.ok(checks.submit(Check.PHARMACY, id)); }

    @PostMapping("/api/pharmacy/checks/{id}/withdraw")
    @PreAuthorize("hasAuthority('pharmacy:stock:check')")
    @Audited(action = "WITHDRAW", module = "PHARMACY", targetType = "PHARMACY_CHECK")
    public ApiResult<Detail> withdrawPharmacyCheck(@PathVariable Long id) { return ApiResult.ok(checks.withdraw(Check.PHARMACY, id)); }

    @PostMapping("/api/pharmacy/checks/{id}/cancel")
    @PreAuthorize("hasAuthority('pharmacy:stock:check')")
    @Audited(action = "VOID", module = "PHARMACY", targetType = "PHARMACY_CHECK")
    public ApiResult<Detail> cancelPharmacyCheck(@PathVariable Long id, @RequestBody ReasonBody b) {
        return ApiResult.ok(checks.cancel(Check.PHARMACY, id, b.reason()));
    }

    @PostMapping("/api/pharmacy/checks/{id}/review")
    @PreAuthorize("hasAuthority('pharmacy:check:review')")
    @Audited(action = "REVIEW_DOC", module = "PHARMACY", targetType = "PHARMACY_CHECK")
    public ApiResult<Detail> reviewPharmacyCheck(@PathVariable Long id) { return ApiResult.ok(checks.review(Check.PHARMACY, id)); }

    @PostMapping("/api/pharmacy/checks/{id}/reject")
    @PreAuthorize("hasAuthority('pharmacy:check:review')")
    @Audited(action = "REJECT", module = "PHARMACY", targetType = "PHARMACY_CHECK")
    public ApiResult<Detail> rejectPharmacyCheck(@PathVariable Long id, @RequestBody ReasonBody b) {
        return ApiResult.ok(checks.reject(Check.PHARMACY, id, b.reason()));
    }

    // ---------------------------------------------------------------- 上下限与采购计划

    @GetMapping("/api/store/limits")
    @PreAuthorize("hasAuthority('store:plan') or hasAuthority('store:alert')")
    public ApiResult<List<StorePlanService.LimitVO>> limits(@RequestParam Long storeId, @RequestParam String kind, @RequestParam(required = false) String keyword) {
        return ApiResult.ok(plans.limits(storeId, kind, keyword));
    }

    @PutMapping("/api/store/limits")
    @PreAuthorize("hasAuthority('store:plan:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "STORE_LIMIT")
    public ApiResult<StorePlanService.LimitVO> saveLimit(@RequestBody StorePlanService.LimitForm f) { return ApiResult.ok(plans.saveLimit(f)); }

    @GetMapping("/api/store/plans/suggest")
    @PreAuthorize("hasAuthority('store:plan:edit')")
    public ApiResult<List<StorePlanService.SuggestRow>> suggest(@RequestParam Long storeId, @RequestParam String kind) {
        return ApiResult.ok(plans.suggest(storeId, kind));
    }

    @GetMapping("/api/store/plans")
    @PreAuthorize("hasAuthority('store:plan') or hasAuthority('store:in:edit')")
    public ApiResult<PageResult<StorePlanService.PlanVO>> plans(PageQuery q, @RequestParam Long storeId, @RequestParam(required = false) String kind,
                                                                @RequestParam(required = false) String status, @RequestParam(required = false) String keyword,
                                                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(plans.page(q, storeId, kind, status, keyword, from, to));
    }

    @GetMapping("/api/store/plans/{id}")
    @PreAuthorize("hasAuthority('store:plan') or hasAuthority('store:in:edit')")
    public ApiResult<PlanDetail> plan(@PathVariable Long id) { return ApiResult.ok(plans.detail(id)); }

    @PostMapping("/api/store/plans")
    @PreAuthorize("hasAuthority('store:plan:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "STORE_PLAN")
    public ApiResult<PlanDetail> createPlan(@RequestBody PlanForm f) { return ApiResult.ok(plans.create(f)); }

    @PutMapping("/api/store/plans/{id}")
    @PreAuthorize("hasAuthority('store:plan:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "STORE_PLAN")
    public ApiResult<PlanDetail> updatePlan(@PathVariable Long id, @RequestBody PlanForm f) { return ApiResult.ok(plans.update(id, f)); }

    @PostMapping("/api/store/plans/{id}/submit")
    @PreAuthorize("hasAuthority('store:plan:edit')")
    @Audited(action = "SUBMIT", module = "STORE", targetType = "STORE_PLAN")
    public ApiResult<PlanDetail> submitPlan(@PathVariable Long id) { return ApiResult.ok(plans.submit(id)); }

    @PostMapping("/api/store/plans/{id}/withdraw")
    @PreAuthorize("hasAuthority('store:plan:edit')")
    @Audited(action = "WITHDRAW", module = "STORE", targetType = "STORE_PLAN")
    public ApiResult<PlanDetail> withdrawPlan(@PathVariable Long id) { return ApiResult.ok(plans.withdraw(id)); }

    @PostMapping("/api/store/plans/{id}/cancel")
    @PreAuthorize("hasAuthority('store:plan:edit')")
    @Audited(action = "VOID", module = "STORE", targetType = "STORE_PLAN")
    public ApiResult<PlanDetail> cancelPlan(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(plans.cancel(id, b.reason())); }

    @PostMapping("/api/store/plans/{id}/close")
    @PreAuthorize("hasAuthority('store:plan:edit')")
    @Audited(action = "CLOSE", module = "STORE", targetType = "STORE_PLAN")
    public ApiResult<PlanDetail> closePlan(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(plans.close(id, b.reason())); }

    @PostMapping("/api/store/plans/{id}/review")
    @PreAuthorize("hasAuthority('store:plan:review')")
    @Audited(action = "REVIEW_DOC", module = "STORE", targetType = "STORE_PLAN")
    public ApiResult<PlanDetail> reviewPlan(@PathVariable Long id) { return ApiResult.ok(plans.review(id)); }

    @PostMapping("/api/store/plans/{id}/reject")
    @PreAuthorize("hasAuthority('store:plan:review')")
    @Audited(action = "REJECT", module = "STORE", targetType = "STORE_PLAN")
    public ApiResult<PlanDetail> rejectPlan(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(plans.reject(id, b.reason())); }

    // ---------------------------------------------------------------- 预警、进销存、调价损益

    @GetMapping("/api/store/alerts")
    @PreAuthorize("hasAuthority('store:alert')")
    public ApiResult<StoreReportService.AlertVO> alerts(@RequestParam Long storeId, @RequestParam String kind) {
        return ApiResult.ok(reports.alerts(storeId, kind));
    }

    @GetMapping("/api/store/report/ledger")
    @PreAuthorize("hasAuthority('store:report')")
    public ApiResult<StockLedger.Report> ledger(@RequestParam Long storeId, @RequestParam String kind,
                                                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(reports.ledger(storeId, kind, from, to));
    }

    @GetMapping("/api/store/report/ledger/export")
    @PreAuthorize("hasAuthority('store:report')")
    public ResponseEntity<byte[]> ledgerExport(@RequestParam Long storeId, @RequestParam String kind,
                                               @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                               @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        StockLedger.Report r = reports.ledger(storeId, kind, from, to);
        return xlsx(reports.ledgerXlsx(r), reports.ledgerFileName(r));
    }

    @GetMapping("/api/store/price-adj")
    @PreAuthorize("hasAuthority('store:report')")
    public ApiResult<StorePriceAdjService.AdjPage> priceAdj(PageQuery q, @RequestParam(required = false) String kind, @RequestParam(required = false) String keyword,
                                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(priceAdj.page(q, kind, keyword, from, to));
    }

    /** 立即计算已生效、尚未计算的调价损益（平时由定时任务每分钟计算）。 */
    @PostMapping("/api/store/price-adj/run")
    @PreAuthorize("hasAuthority('store:report')")
    @Audited(action = "CREATE", module = "STORE", targetType = "PRICE_ADJ")
    public ApiResult<Map<String, Integer>> runPriceAdj() { return ApiResult.ok(Map.of("created", priceAdj.process(LocalDateTime.now()))); }

    static ResponseEntity<byte[]> xlsx(byte[] body, String fileName) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(body);
    }
}
