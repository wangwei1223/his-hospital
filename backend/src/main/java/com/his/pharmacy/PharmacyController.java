package com.his.pharmacy;

import com.his.audit.Audited;
import com.his.catalog.CatalogServices;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 门诊药房：审方、配药、发药、退药；药房库存。药房范围按用户数据范围校验。 */
@RestController
@RequestMapping("/api/pharmacy")
public class PharmacyController {
    private final DispenseService dispense;
    private final StockService stock;
    private final PharmacyAccess access;
    private final CatalogServices.DrugService drugs;

    private final com.his.clinical.InpatientOrderService ipOrders;
    private final LotTraceService trace;
    private final com.his.common.i18n.Messages messages;

    public PharmacyController(DispenseService dispense, StockService stock, PharmacyAccess access, CatalogServices.DrugService drugs,
                              com.his.clinical.InpatientOrderService ipOrders, LotTraceService trace, com.his.common.i18n.Messages messages) {
        this.dispense = dispense; this.stock = stock; this.access = access; this.drugs = drugs; this.ipOrders = ipOrders; this.trace = trace;
        this.messages = messages;
    }

    // ------------------------------------------------------------------ 住院医嘱审核（IPD-05）

    public record IpReviewBody(Long pharmacyId, List<Long> ids, Boolean ok, String comment) {}

    @GetMapping("/ipd-orders")
    @PreAuthorize("hasAuthority('pharmacy:ipd')")
    public ApiResult<List<com.his.clinical.InpatientOrderService.PatientOrders>> ipdQueue(@RequestParam Long pharmacyId) {
        access.require(pharmacyId);
        return ApiResult.ok(ipOrders.pharmQueue(pharmacyId));
    }

    @PostMapping("/ipd-orders/review")
    @PreAuthorize("hasAuthority('pharmacy:ipd')")
    @Audited(action = "REVIEW_ORDER", module = "PHARMACY", targetType = "ORDER")
    public ApiResult<List<com.his.clinical.InpatientOrderService.OrderVO>> ipdReview(@RequestBody IpReviewBody b) {
        access.require(b.pharmacyId());
        return ApiResult.ok(ipOrders.pharmReview(b.pharmacyId(), new com.his.clinical.InpatientOrderService.ReviewForm(b.ids(), b.ok(), b.comment())));
    }

    public record DrugOption(String code, String name, String nameEn, String spec, String drugCategory, String unit, String packUnit, BigDecimal packQty) {}

    @GetMapping("/pharmacies")
    @PreAuthorize("hasAuthority('pharmacy')")
    public ApiResult<List<PharmacyAccess.PharmacyVO>> pharmacies() { return ApiResult.ok(access.mine()); }

    @GetMapping("/settings")
    @PreAuthorize("hasAuthority('pharmacy')")
    public ApiResult<Map<String, Object>> settings() { return ApiResult.ok(dispense.settings()); }

    /** 入库、盘点、请领选药。 */
    @GetMapping("/drugs")
    @PreAuthorize("hasAuthority('pharmacy:stock') or hasAuthority('pharmacy:req')")
    public ApiResult<List<DrugOption>> drugs(@RequestParam(required = false) String keyword) {
        return ApiResult.ok(drugs.options(keyword, 20, null).stream().map(d -> new DrugOption(d.getCode(), d.getName(), d.getNameEn(), d.getSpec(),
                d.getDrugCategory(), d.getUnit(), d.getPackUnit(), d.getPackQty())).toList());
    }

    // ------------------------------------------------------------------ 审方 / 发药

    @GetMapping("/review/tasks")
    @PreAuthorize("hasAuthority('pharmacy:review')")
    public ApiResult<PageResult<DispenseService.TaskVO>> reviewQueue(PageQuery q, @RequestParam Long pharmacyId,
            @RequestParam(required = false) String state, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResult.ok(dispense.reviewQueue(q, pharmacyId, state, date));
    }

    @GetMapping("/dispense/tasks")
    @PreAuthorize("hasAuthority('pharmacy:dispense')")
    public ApiResult<PageResult<DispenseService.TaskVO>> dispenseQueue(PageQuery q, @RequestParam Long pharmacyId,
            @RequestParam(required = false) String state, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) String keyword) {
        return ApiResult.ok(dispense.dispenseQueue(q, pharmacyId, state, date, keyword));
    }

    @GetMapping("/tasks/{id}")
    @PreAuthorize("hasAuthority('pharmacy:review') or hasAuthority('pharmacy:dispense')")
    public ApiResult<DispenseService.TaskDetail> detail(@PathVariable Long id) { return ApiResult.ok(dispense.detail(id)); }

    @PostMapping("/tasks/{id}/review")
    @PreAuthorize("hasAuthority('pharmacy:review')")
    @Audited(action = "REVIEW_RX", module = "PHARMACY", targetType = "RX_TASK")
    public ApiResult<DispenseService.TaskDetail> review(@PathVariable Long id, @RequestBody DispenseService.ReviewForm f) {
        return ApiResult.ok(dispense.review(id, f));
    }

    @PostMapping("/tasks/{id}/prepare")
    @PreAuthorize("hasAuthority('pharmacy:dispense')")
    @Audited(action = "PREPARE_RX", module = "PHARMACY", targetType = "RX_TASK")
    public ApiResult<DispenseService.TaskDetail> prepare(@PathVariable Long id) { return ApiResult.ok(dispense.prepare(id)); }

    @PostMapping("/tasks/{id}/dispense")
    @PreAuthorize("hasAuthority('pharmacy:dispense')")
    @Audited(action = "DISPENSE", module = "PHARMACY", targetType = "RX_TASK")
    public ApiResult<DispenseService.TaskDetail> dispense(@PathVariable Long id) { return ApiResult.ok(dispense.dispense(id)); }

    @PostMapping("/tasks/{id}/return")
    @PreAuthorize("hasAuthority('pharmacy:return')")
    @Audited(action = "RETURN_DRUG", module = "PHARMACY", targetType = "RX_TASK")
    public ApiResult<DispenseService.TaskDetail> returnDrugs(@PathVariable Long id, @RequestBody DispenseService.ReturnForm f) {
        return ApiResult.ok(dispense.returnDrugs(id, f));
    }

    // ------------------------------------------------------------------ 库存

    @GetMapping("/stock")
    @PreAuthorize("hasAuthority('pharmacy:stock')")
    public ApiResult<PageResult<StockService.StockVO>> stock(PageQuery q, @RequestParam Long pharmacyId,
            @RequestParam(required = false) String keyword, @RequestParam(required = false, defaultValue = "false") boolean low) {
        return ApiResult.ok(stock.page(q, pharmacyId, keyword, low));
    }

    @PutMapping("/stock/{id}")
    @PreAuthorize("hasAuthority('pharmacy:stock:in') or hasAuthority('pharmacy:stock:check')")
    @Audited(action = "UPDATE", module = "PHARMACY", targetType = "STOCK")
    public ApiResult<StockService.StockVO> setting(@PathVariable Long id, @RequestBody StockService.SettingForm f) {
        return ApiResult.ok(stock.setting(id, f));
    }

    @GetMapping("/stock/lots")
    @PreAuthorize("hasAuthority('pharmacy:stock') or hasAuthority('pharmacy:req')")
    public ApiResult<List<StockService.LotVO>> lots(@RequestParam Long pharmacyId, @RequestParam(required = false) String drugCode,
                                                   @RequestParam(required = false) String keyword) {
        return ApiResult.ok(stock.lots(pharmacyId, drugCode, keyword));
    }

    /** 批号追溯：该批次的全部流水，发药 / 退药带患者。 */
    @GetMapping("/stock/lots/{lotId}/trace")
    @PreAuthorize("hasAuthority('pharmacy:stock')")
    public ApiResult<LotTraceService.TraceVO> trace(@PathVariable Long lotId) { return ApiResult.ok(trace.trace(lotId)); }

    /** 库存对账：总数 = 批次合计 = 流水合计，批次 = 批次流水；过期批次提示。 */
    @GetMapping("/stock/reconcile")
    @PreAuthorize("hasAuthority('pharmacy:stock')")
    public ApiResult<LotTraceService.ReconcileVO> reconcile(@RequestParam Long pharmacyId) { return ApiResult.ok(trace.reconcile(pharmacyId)); }

    /** 库存预警：过期、近效期批次与低于下限的药品。 */
    @GetMapping("/stock/alerts")
    @PreAuthorize("hasAuthority('pharmacy:stock')")
    public ApiResult<LotTraceService.AlertVO> alerts(@RequestParam Long pharmacyId) { return ApiResult.ok(trace.alerts(pharmacyId)); }

    /** 药房进销存汇总。 */
    @GetMapping("/report/ledger")
    @PreAuthorize("hasAuthority('pharmacy:report')")
    public ApiResult<com.his.common.report.StockLedger.Report> ledger(@RequestParam Long pharmacyId,
                                                                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(trace.ledger(pharmacyId, from, to));
    }

    @GetMapping("/report/ledger/export")
    @PreAuthorize("hasAuthority('pharmacy:report')")
    public org.springframework.http.ResponseEntity<byte[]> ledgerExport(@RequestParam Long pharmacyId,
                                                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        var r = trace.ledger(pharmacyId, from, to);
        boolean en = "en".equals(org.springframework.context.i18n.LocaleContextHolder.getLocale().getLanguage());
        byte[] body = com.his.common.report.StockLedger.xlsx(r, messages::get, en, messages::get);
        String name = messages.get("ledger.file", r.deptName(), String.valueOf(r.from()), String.valueOf(r.to())) + ".xlsx";
        return org.springframework.http.ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, org.springframework.http.ContentDisposition.attachment()
                        .filename(name, java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .contentType(org.springframework.http.MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(body);
    }

    @GetMapping("/stock/logs")
    @PreAuthorize("hasAuthority('pharmacy:stock')")
    public ApiResult<PageResult<StockService.LogVO>> logs(PageQuery q, @RequestParam Long pharmacyId,
            @RequestParam(required = false) String drugCode, @RequestParam(required = false) String changeType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(stock.logs(q, pharmacyId, drugCode, changeType, from, to));
    }

    @GetMapping("/stock/docs")
    @PreAuthorize("hasAuthority('pharmacy:stock')")
    public ApiResult<PageResult<StockService.DocVO>> docs(PageQuery q, @RequestParam Long pharmacyId,
            @RequestParam(required = false) String docType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(stock.docs(q, pharmacyId, docType, from, to));
    }

    @GetMapping("/stock/docs/{id}")
    @PreAuthorize("hasAuthority('pharmacy:stock')")
    public ApiResult<StockService.DocDetail> doc(@PathVariable Long id) { return ApiResult.ok(stock.doc(id)); }

    @PostMapping("/stock/in")
    @PreAuthorize("hasAuthority('pharmacy:stock:in')")
    @Audited(action = "STOCK_IN", module = "PHARMACY", targetType = "STOCK_DOC")
    public ApiResult<StockService.DocDetail> stockIn(@RequestBody StockService.InForm f) { return ApiResult.ok(stock.stockIn(f)); }

    @PostMapping("/stock/check")
    @PreAuthorize("hasAuthority('pharmacy:stock:check')")
    @Audited(action = "STOCK_CHECK", module = "PHARMACY", targetType = "STOCK_DOC")
    public ApiResult<StockService.DocDetail> check(@RequestBody StockService.CheckForm f) { return ApiResult.ok(stock.check(f)); }
}
