package com.his.store;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.store.StoreDocSupport.DocDetail;
import com.his.store.StoreDocSupport.DocForm;
import com.his.store.StoreDocSupport.DocVO;
import com.his.store.StoreReqService.ReqDetail;
import com.his.store.StoreReqService.ReqForm;
import com.his.store.StoreReqService.ReqVO;
import com.his.store.StoreTransferService.RetForm;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 药库 ↔ 药房调拨、退供应商、报损。
 * /api/store/...：库房一侧（store:out / store:writeoff）；/api/store/pharm/...：药房一侧（pharmacy:req）。
 */
@RestController
@RequestMapping("/api/store")
public class StoreTransferController {
    private final StoreReqService reqs;
    private final StoreTransferService transfer;
    private final StoreWriteoffService writeoff;
    private final StoreStockService stock;
    private final StoreDocSupport support;
    private final StoreAccess access;

    public StoreTransferController(StoreReqService reqs, StoreTransferService transfer, StoreWriteoffService writeoff, StoreStockService stock,
                                   StoreDocSupport support, StoreAccess access) {
        this.reqs = reqs; this.transfer = transfer; this.writeoff = writeoff; this.stock = stock; this.support = support; this.access = access;
    }

    public record ReasonBody(String reason) {}

    // ================================================================ 库房一侧

    @GetMapping("/lots/options")
    @PreAuthorize("hasAuthority('store:out:edit') or hasAuthority('store:writeoff:edit') or hasAuthority('store:dept:edit')")
    public ApiResult<List<StoreStockService.LotVO>> lotOptions(@RequestParam Long storeId, @RequestParam String kind, @RequestParam(required = false) String keyword,
                                                              @RequestParam(required = false) Long supplierId, @RequestParam(defaultValue = "true") boolean usable) {
        return ApiResult.ok(stock.lotOptions(storeId, kind, keyword, supplierId, usable));
    }

    @GetMapping("/todo")
    @PreAuthorize("hasAuthority('store:out')")
    public ApiResult<Map<String, Long>> todo(@RequestParam Long storeId) { return ApiResult.ok(transfer.storeTodo(storeId)); }

    // ---------------------------------------------------------------- 请领单（库房处理）

    @GetMapping("/req")
    @PreAuthorize("hasAuthority('store:out')")
    public ApiResult<PageResult<ReqVO>> storeReqs(PageQuery q, @RequestParam Long storeId, @RequestParam(required = false) String status,
                                                  @RequestParam(required = false) String keyword,
                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(reqs.page(q, storeId, null, status, keyword, from, to));
    }

    @GetMapping("/req/{id}")
    @PreAuthorize("hasAuthority('store:out') or hasAuthority('pharmacy:req')")
    public ApiResult<ReqDetail> req(@PathVariable Long id) { return ApiResult.ok(reqs.detail(id, support)); }

    @PostMapping("/req/{id}/issue")
    @PreAuthorize("hasAuthority('store:out:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "STORE_OUT")
    public ApiResult<DocDetail> issue(@PathVariable Long id) { return ApiResult.ok(transfer.issueFromReq(id)); }

    @PostMapping("/req/{id}/close")
    @PreAuthorize("hasAuthority('store:out:edit')")
    @Audited(action = "CLOSE", module = "STORE", targetType = "STORE_REQ")
    public ApiResult<ReqVO> closeReq(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(reqs.close(id, b.reason())); }

    // ---------------------------------------------------------------- 出库单 / 退库单（库房）

    @GetMapping("/out")
    @PreAuthorize("hasAuthority('store:out')")
    public ApiResult<PageResult<DocVO>> outDocs(PageQuery q, @RequestParam Long storeId, @RequestParam(required = false) String docType,
                                               @RequestParam(required = false) String status, @RequestParam(required = false) String keyword,
                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(transfer.page(q, docType, storeId, null, status, keyword, from, to));
    }

    @GetMapping("/out/{id}")
    @PreAuthorize("hasAuthority('store:out') or hasAuthority('pharmacy:req')")
    public ApiResult<DocDetail> outDoc(@PathVariable Long id) { return ApiResult.ok(transfer.detail(id)); }

    @PostMapping("/out")
    @PreAuthorize("hasAuthority('store:out:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "STORE_OUT")
    public ApiResult<DocDetail> createOut(@RequestBody DocForm f) { return ApiResult.ok(transfer.createOut(f)); }

    @PutMapping("/out/{id}")
    @PreAuthorize("hasAuthority('store:out:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "STORE_OUT")
    public ApiResult<DocDetail> updateOut(@PathVariable Long id, @RequestBody DocForm f) { return ApiResult.ok(transfer.updateOut(id, f)); }

    @PostMapping("/out/{id}/submit")
    @PreAuthorize("hasAuthority('store:out:edit')")
    @Audited(action = "SUBMIT", module = "STORE", targetType = "STORE_OUT")
    public ApiResult<DocDetail> submitOut(@PathVariable Long id) { return ApiResult.ok(transfer.submitOut(id)); }

    @PostMapping("/out/{id}/withdraw")
    @PreAuthorize("hasAuthority('store:out:edit')")
    @Audited(action = "WITHDRAW", module = "STORE", targetType = "STORE_OUT")
    public ApiResult<DocDetail> withdrawOut(@PathVariable Long id) { return ApiResult.ok(transfer.withdrawOut(id)); }

    @PostMapping("/out/{id}/cancel")
    @PreAuthorize("hasAuthority('store:out:edit')")
    @Audited(action = "VOID", module = "STORE", targetType = "STORE_OUT")
    public ApiResult<DocDetail> cancelOut(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(transfer.cancelOut(id, b.reason())); }

    @PostMapping("/out/{id}/review")
    @PreAuthorize("hasAuthority('store:out:review')")
    @Audited(action = "REVIEW_DOC", module = "STORE", targetType = "STORE_OUT")
    public ApiResult<DocDetail> reviewOut(@PathVariable Long id) { return ApiResult.ok(transfer.reviewOut(id)); }

    @PostMapping("/out/{id}/reject")
    @PreAuthorize("hasAuthority('store:out:review')")
    @Audited(action = "REJECT", module = "STORE", targetType = "STORE_OUT")
    public ApiResult<DocDetail> rejectOut(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(transfer.rejectOut(id, b.reason())); }

    @PostMapping("/ret/{id}/receive")
    @PreAuthorize("hasAuthority('store:out:edit')")
    @Audited(action = "RECEIVE", module = "STORE", targetType = "STORE_RET")
    public ApiResult<DocDetail> receiveRet(@PathVariable Long id) { return ApiResult.ok(transfer.receiveRet(id)); }

    @PostMapping("/ret/{id}/refuse")
    @PreAuthorize("hasAuthority('store:out:edit')")
    @Audited(action = "REFUSE", module = "STORE", targetType = "STORE_RET")
    public ApiResult<DocDetail> refuseRet(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(transfer.refuseRet(id, b.reason())); }

    // ---------------------------------------------------------------- 退供应商 / 报损

    @GetMapping("/writeoff")
    @PreAuthorize("hasAuthority('store:writeoff')")
    public ApiResult<PageResult<DocVO>> writeoffs(PageQuery q, @RequestParam Long storeId, @RequestParam(required = false) String docType,
                                                 @RequestParam(required = false) String status, @RequestParam(required = false) String keyword,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(writeoff.page(q, docType, storeId, status, keyword, from, to));
    }

    @GetMapping("/writeoff/{id}")
    @PreAuthorize("hasAuthority('store:writeoff')")
    public ApiResult<DocDetail> writeoffDoc(@PathVariable Long id) { return ApiResult.ok(writeoff.detail(id)); }

    @PostMapping("/writeoff/{type}")
    @PreAuthorize("hasAuthority('store:writeoff:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "STORE_WRITEOFF")
    public ApiResult<DocDetail> createWriteoff(@PathVariable String type, @RequestBody DocForm f) { return ApiResult.ok(writeoff.create(type, f)); }

    @PutMapping("/writeoff/{id}")
    @PreAuthorize("hasAuthority('store:writeoff:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "STORE_WRITEOFF")
    public ApiResult<DocDetail> updateWriteoff(@PathVariable Long id, @RequestBody DocForm f) { return ApiResult.ok(writeoff.update(id, f)); }

    @PostMapping("/writeoff/{id}/submit")
    @PreAuthorize("hasAuthority('store:writeoff:edit')")
    @Audited(action = "SUBMIT", module = "STORE", targetType = "STORE_WRITEOFF")
    public ApiResult<DocDetail> submitWriteoff(@PathVariable Long id) { return ApiResult.ok(writeoff.submit(id)); }

    @PostMapping("/writeoff/{id}/withdraw")
    @PreAuthorize("hasAuthority('store:writeoff:edit')")
    @Audited(action = "WITHDRAW", module = "STORE", targetType = "STORE_WRITEOFF")
    public ApiResult<DocDetail> withdrawWriteoff(@PathVariable Long id) { return ApiResult.ok(writeoff.withdraw(id)); }

    @PostMapping("/writeoff/{id}/cancel")
    @PreAuthorize("hasAuthority('store:writeoff:edit')")
    @Audited(action = "VOID", module = "STORE", targetType = "STORE_WRITEOFF")
    public ApiResult<DocDetail> cancelWriteoff(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(writeoff.cancel(id, b.reason())); }

    @PostMapping("/writeoff/{id}/review")
    @PreAuthorize("hasAuthority('store:writeoff:review')")
    @Audited(action = "REVIEW_DOC", module = "STORE", targetType = "STORE_WRITEOFF")
    public ApiResult<DocDetail> reviewWriteoff(@PathVariable Long id) { return ApiResult.ok(writeoff.review(id)); }

    @PostMapping("/writeoff/{id}/reject")
    @PreAuthorize("hasAuthority('store:writeoff:review')")
    @Audited(action = "REJECT", module = "STORE", targetType = "STORE_WRITEOFF")
    public ApiResult<DocDetail> rejectWriteoff(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(writeoff.reject(id, b.reason())); }

    // ================================================================ 药房一侧

    @GetMapping("/pharm/stores")
    @PreAuthorize("hasAuthority('pharmacy:req')")
    public ApiResult<List<StoreAccess.StoreVO>> drugStores() { return ApiResult.ok(access.drugStores()); }

    @GetMapping("/pharm/todo")
    @PreAuthorize("hasAuthority('pharmacy:req')")
    public ApiResult<Map<String, Long>> pharmTodo(@RequestParam Long pharmacyId) { return ApiResult.ok(transfer.pharmacyTodo(pharmacyId)); }

    @GetMapping("/pharm/req")
    @PreAuthorize("hasAuthority('pharmacy:req')")
    public ApiResult<PageResult<ReqVO>> pharmReqs(PageQuery q, @RequestParam Long pharmacyId, @RequestParam(required = false) String status,
                                                  @RequestParam(required = false) String keyword,
                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(reqs.page(q, null, pharmacyId, status, keyword, from, to));
    }

    @PostMapping("/pharm/req")
    @PreAuthorize("hasAuthority('pharmacy:req:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "STORE_REQ")
    public ApiResult<ReqVO> createReq(@RequestBody ReqForm f) { return ApiResult.ok(reqs.create(f)); }

    @PutMapping("/pharm/req/{id}")
    @PreAuthorize("hasAuthority('pharmacy:req:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "STORE_REQ")
    public ApiResult<ReqVO> updateReq(@PathVariable Long id, @RequestBody ReqForm f) { return ApiResult.ok(reqs.update(id, f)); }

    @PostMapping("/pharm/req/{id}/submit")
    @PreAuthorize("hasAuthority('pharmacy:req:edit')")
    @Audited(action = "SUBMIT", module = "STORE", targetType = "STORE_REQ")
    public ApiResult<ReqVO> submitReq(@PathVariable Long id) { return ApiResult.ok(reqs.submit(id)); }

    @PostMapping("/pharm/req/{id}/withdraw")
    @PreAuthorize("hasAuthority('pharmacy:req:edit')")
    @Audited(action = "WITHDRAW", module = "STORE", targetType = "STORE_REQ")
    public ApiResult<ReqVO> withdrawReq(@PathVariable Long id) { return ApiResult.ok(reqs.withdraw(id)); }

    @PostMapping("/pharm/req/{id}/cancel")
    @PreAuthorize("hasAuthority('pharmacy:req:edit')")
    @Audited(action = "VOID", module = "STORE", targetType = "STORE_REQ")
    public ApiResult<ReqVO> cancelReq(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(reqs.cancel(id, b.reason())); }

    @GetMapping("/pharm/docs")
    @PreAuthorize("hasAuthority('pharmacy:req')")
    public ApiResult<PageResult<DocVO>> pharmDocs(PageQuery q, @RequestParam Long pharmacyId, @RequestParam(required = false) String docType,
                                                 @RequestParam(required = false) String status, @RequestParam(required = false) String keyword,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(transfer.page(q, docType, null, pharmacyId, status, keyword, from, to));
    }

    @PostMapping("/pharm/out/{id}/receive")
    @PreAuthorize("hasAuthority('pharmacy:req:edit')")
    @Audited(action = "RECEIVE", module = "STORE", targetType = "STORE_OUT")
    public ApiResult<DocDetail> receiveOut(@PathVariable Long id) { return ApiResult.ok(transfer.receiveOut(id)); }

    @PostMapping("/pharm/out/{id}/refuse")
    @PreAuthorize("hasAuthority('pharmacy:req:edit')")
    @Audited(action = "REFUSE", module = "STORE", targetType = "STORE_OUT")
    public ApiResult<DocDetail> refuseOut(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(transfer.refuseOut(id, b.reason())); }

    @PostMapping("/pharm/ret")
    @PreAuthorize("hasAuthority('pharmacy:req:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "STORE_RET")
    public ApiResult<DocDetail> createRet(@RequestBody RetForm f) { return ApiResult.ok(transfer.createRet(f)); }

    @PutMapping("/pharm/ret/{id}")
    @PreAuthorize("hasAuthority('pharmacy:req:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "STORE_RET")
    public ApiResult<DocDetail> updateRet(@PathVariable Long id, @RequestBody RetForm f) { return ApiResult.ok(transfer.updateRet(id, f)); }

    @PostMapping("/pharm/ret/{id}/submit")
    @PreAuthorize("hasAuthority('pharmacy:req:edit')")
    @Audited(action = "SUBMIT", module = "STORE", targetType = "STORE_RET")
    public ApiResult<DocDetail> submitRet(@PathVariable Long id) { return ApiResult.ok(transfer.submitRet(id)); }

    @PostMapping("/pharm/ret/{id}/cancel")
    @PreAuthorize("hasAuthority('pharmacy:req:edit')")
    @Audited(action = "VOID", module = "STORE", targetType = "STORE_RET")
    public ApiResult<DocDetail> cancelRet(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(transfer.cancelRet(id, b.reason())); }
}
