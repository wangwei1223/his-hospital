package com.his.store;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 库房（药库 / 物资库）：供应商、采购入库、批次库存。 */
@RestController
@RequestMapping("/api/store")
public class StoreController {
    private final StoreAccess access;
    private final StoreItems items;
    private final SupplierService suppliers;
    private final StoreInService in;
    private final StoreStockService stock;
    private final StoreTraceService trace;

    public StoreController(StoreAccess access, StoreItems items, SupplierService suppliers, StoreInService in, StoreStockService stock,
                           StoreTraceService trace) {
        this.access = access; this.items = items; this.suppliers = suppliers; this.in = in; this.stock = stock; this.trace = trace;
    }

    public record ReasonBody(String reason) {}
    public record StatusBody(Integer status) {}

    @GetMapping("/stores")
    @PreAuthorize("hasAuthority('store:in') or hasAuthority('store:stock')")
    public ApiResult<List<StoreAccess.StoreVO>> stores() { return ApiResult.ok(access.mine()); }

    @GetMapping("/items")
    @PreAuthorize("hasAuthority('store:in:edit')")
    public ApiResult<List<StoreItems.Item>> itemOptions(@RequestParam String kind, @RequestParam(required = false) String keyword) {
        return ApiResult.ok(items.options(kind, keyword));
    }

    // ---------------------------------------------------------------- 供应商

    @GetMapping("/suppliers")
    @PreAuthorize("hasAuthority('store:supplier')")
    public ApiResult<PageResult<SupplierService.SupplierVO>> suppliers(PageQuery q, @RequestParam(required = false) String keyword,
                                                                      @RequestParam(required = false) String kind, @RequestParam(required = false) Integer status) {
        return ApiResult.ok(suppliers.page(q, keyword, kind, status));
    }

    @GetMapping("/suppliers/options")
    @PreAuthorize("hasAuthority('store:in:edit')")
    public ApiResult<List<SupplierService.SupplierVO>> supplierOptions(@RequestParam(required = false) String kind, @RequestParam(required = false) String keyword) {
        return ApiResult.ok(suppliers.options(kind, keyword));
    }

    @PostMapping("/suppliers")
    @PreAuthorize("hasAuthority('store:supplier:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "SUPPLIER")
    public ApiResult<SupplierService.SupplierVO> createSupplier(@RequestBody SupplierService.Form f) { return ApiResult.ok(suppliers.save(null, f)); }

    @PutMapping("/suppliers/{id}")
    @PreAuthorize("hasAuthority('store:supplier:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "SUPPLIER")
    public ApiResult<SupplierService.SupplierVO> updateSupplier(@PathVariable Long id, @RequestBody SupplierService.Form f) { return ApiResult.ok(suppliers.save(id, f)); }

    @PutMapping("/suppliers/{id}/status")
    @PreAuthorize("hasAuthority('store:supplier:edit')")
    @Audited(action = "SET_STATUS", module = "STORE", targetType = "SUPPLIER")
    public ApiResult<SupplierService.SupplierVO> supplierStatus(@PathVariable Long id, @RequestBody StatusBody b) {
        return ApiResult.ok(suppliers.setStatus(id, b.status() == null ? 0 : b.status()));
    }

    // ---------------------------------------------------------------- 采购入库

    @GetMapping("/in")
    @PreAuthorize("hasAuthority('store:in')")
    public ApiResult<PageResult<StoreInService.DocVO>> inDocs(PageQuery q, @RequestParam Long storeId, @RequestParam(required = false) String status,
                                                            @RequestParam(required = false) String keyword,
                                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(in.page(q, storeId, status, keyword, from, to));
    }

    @GetMapping("/in/pending")
    @PreAuthorize("hasAuthority('store:in')")
    public ApiResult<Map<Long, Long>> inPending() { return ApiResult.ok(in.pendingCounts()); }

    @GetMapping("/in/{id}")
    @PreAuthorize("hasAuthority('store:in')")
    public ApiResult<StoreInService.DocDetail> inDoc(@PathVariable Long id) { return ApiResult.ok(in.detail(id)); }

    @PostMapping("/in")
    @PreAuthorize("hasAuthority('store:in:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "STORE_IN")
    public ApiResult<StoreInService.DocDetail> createIn(@RequestBody StoreInService.InForm f) { return ApiResult.ok(in.create(f)); }

    @PutMapping("/in/{id}")
    @PreAuthorize("hasAuthority('store:in:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "STORE_IN")
    public ApiResult<StoreInService.DocDetail> updateIn(@PathVariable Long id, @RequestBody StoreInService.InForm f) { return ApiResult.ok(in.update(id, f)); }

    @PostMapping("/in/{id}/submit")
    @PreAuthorize("hasAuthority('store:in:edit')")
    @Audited(action = "SUBMIT", module = "STORE", targetType = "STORE_IN")
    public ApiResult<StoreInService.DocDetail> submitIn(@PathVariable Long id) { return ApiResult.ok(in.submit(id)); }

    @PostMapping("/in/{id}/withdraw")
    @PreAuthorize("hasAuthority('store:in:edit')")
    @Audited(action = "WITHDRAW", module = "STORE", targetType = "STORE_IN")
    public ApiResult<StoreInService.DocDetail> withdrawIn(@PathVariable Long id) { return ApiResult.ok(in.withdraw(id)); }

    @PostMapping("/in/{id}/cancel")
    @PreAuthorize("hasAuthority('store:in:edit')")
    @Audited(action = "VOID", module = "STORE", targetType = "STORE_IN")
    public ApiResult<StoreInService.DocDetail> cancelIn(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(in.cancel(id, b.reason())); }

    @PostMapping("/in/{id}/review")
    @PreAuthorize("hasAuthority('store:in:review')")
    @Audited(action = "REVIEW_DOC", module = "STORE", targetType = "STORE_IN")
    public ApiResult<StoreInService.DocDetail> reviewIn(@PathVariable Long id) { return ApiResult.ok(in.review(id)); }

    @PostMapping("/in/{id}/reject")
    @PreAuthorize("hasAuthority('store:in:review')")
    @Audited(action = "REJECT", module = "STORE", targetType = "STORE_IN")
    public ApiResult<StoreInService.DocDetail> rejectIn(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(in.reject(id, b.reason())); }

    // ---------------------------------------------------------------- 库存

    @GetMapping("/stock/summary")
    @PreAuthorize("hasAuthority('store:stock')")
    public ApiResult<PageResult<StoreStockService.SummaryVO>> summary(PageQuery q, @RequestParam Long storeId, @RequestParam String kind,
                                                                     @RequestParam(required = false) String keyword) {
        return ApiResult.ok(stock.summary(q, storeId, kind, keyword));
    }

    @GetMapping("/stock/lots")
    @PreAuthorize("hasAuthority('store:stock')")
    public ApiResult<PageResult<StoreStockService.LotVO>> lots(PageQuery q, @RequestParam Long storeId, @RequestParam String kind,
                                                              @RequestParam(required = false) String keyword, @RequestParam(required = false) String itemCode,
                                                              @RequestParam(required = false) String expiry, @RequestParam(defaultValue = "false") boolean empty) {
        return ApiResult.ok(stock.lots(q, storeId, kind, keyword, itemCode, expiry, empty));
    }

    @GetMapping("/stock/logs")
    @PreAuthorize("hasAuthority('store:stock')")
    public ApiResult<PageResult<StoreStockService.LogVO>> logs(PageQuery q, @RequestParam Long storeId, @RequestParam String kind,
                                                              @RequestParam(required = false) String itemCode, @RequestParam(required = false) String changeType,
                                                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(stock.logs(q, storeId, kind, itemCode, changeType, from, to));
    }

    /** 批号追溯：批次流水 + 在各药房的去向。 */
    @GetMapping("/stock/lots/{id}/trace")
    @PreAuthorize("hasAuthority('store:stock')")
    public ApiResult<StoreTraceService.TraceVO> trace(@PathVariable Long id) { return ApiResult.ok(trace.trace(id)); }

    /** 库存对账：批次 = 批次流水；过期批次、在途单据、未结单据。 */
    @GetMapping("/stock/reconcile")
    @PreAuthorize("hasAuthority('store:stock')")
    public ApiResult<StoreTraceService.ReconcileVO> reconcile(@RequestParam Long storeId, @RequestParam String kind) {
        return ApiResult.ok(trace.reconcile(storeId, kind));
    }
}
