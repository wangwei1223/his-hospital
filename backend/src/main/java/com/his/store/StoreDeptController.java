package com.his.store;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.org.Dept;
import com.his.store.StoreDeptService.ConsumeReport;
import com.his.store.StoreDeptService.ReqDetail;
import com.his.store.StoreDeptService.ReqForm;
import com.his.store.StoreDeptService.ReqVO;
import com.his.store.StoreDeptService.RetForm;
import com.his.store.StoreDeptService.Returnable;
import com.his.store.StoreDocSupport.DocDetail;
import com.his.store.StoreDocSupport.DocForm;
import com.his.store.StoreDocSupport.DocVO;
import com.his.store.StoreTransferController.ReasonBody;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 耗材科室领用。/api/store/dept/...：物资库一侧（store:dept*）；/api/material/...：科室一侧（material:req*）。
 */
@RestController
public class StoreDeptController {
    private final StoreDeptService svc;
    private final StoreConsumeExport export;

    public StoreDeptController(StoreDeptService svc, StoreConsumeExport export) { this.svc = svc; this.export = export; }

    public record DeptOption(Long id, String code, String name, String nameEn, String unitType) {}

    // ================================================================ 物资库一侧

    @GetMapping("/api/store/dept/todo")
    @PreAuthorize("hasAuthority('store:dept')")
    public ApiResult<Map<String, Long>> storeTodo(@RequestParam Long storeId) { return ApiResult.ok(svc.storeTodo(storeId)); }

    @GetMapping("/api/store/dept/consumers")
    @PreAuthorize("hasAuthority('store:dept') or hasAuthority('store:consume')")
    public ApiResult<List<DeptOption>> allConsumers() {
        return ApiResult.ok(svc.consumersAll().stream().map(StoreDeptController::opt).toList());
    }

    @GetMapping("/api/store/dept/reqs")
    @PreAuthorize("hasAuthority('store:dept')")
    public ApiResult<PageResult<ReqVO>> storeReqs(PageQuery q, @RequestParam Long storeId, @RequestParam(required = false) String status,
                                                  @RequestParam(required = false) String keyword,
                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(svc.reqPage(q, storeId, null, status, keyword, from, to));
    }

    @PostMapping("/api/store/dept/reqs/{id}/issue")
    @PreAuthorize("hasAuthority('store:dept:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "STORE_DOUT")
    public ApiResult<DocDetail> issue(@PathVariable Long id) { return ApiResult.ok(svc.issueFromReq(id)); }

    @PostMapping("/api/store/dept/reqs/{id}/close")
    @PreAuthorize("hasAuthority('store:dept:edit')")
    @Audited(action = "CLOSE", module = "STORE", targetType = "STORE_DREQ")
    public ApiResult<ReqVO> closeReq(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(svc.closeReq(id, b.reason())); }

    @GetMapping("/api/store/dept/docs")
    @PreAuthorize("hasAuthority('store:dept')")
    public ApiResult<PageResult<DocVO>> storeDocs(PageQuery q, @RequestParam Long storeId, @RequestParam(required = false) String docType,
                                                  @RequestParam(required = false) String status, @RequestParam(required = false) String keyword,
                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(svc.docPage(q, docType, storeId, null, status, keyword, from, to));
    }

    @PostMapping("/api/store/dept/out")
    @PreAuthorize("hasAuthority('store:dept:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "STORE_DOUT")
    public ApiResult<DocDetail> createOut(@RequestBody DocForm f) { return ApiResult.ok(svc.createOut(f)); }

    @PutMapping("/api/store/dept/out/{id}")
    @PreAuthorize("hasAuthority('store:dept:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "STORE_DOUT")
    public ApiResult<DocDetail> updateOut(@PathVariable Long id, @RequestBody DocForm f) { return ApiResult.ok(svc.updateOut(id, f)); }

    @PostMapping("/api/store/dept/out/{id}/submit")
    @PreAuthorize("hasAuthority('store:dept:edit')")
    @Audited(action = "SUBMIT", module = "STORE", targetType = "STORE_DOUT")
    public ApiResult<DocDetail> submitOut(@PathVariable Long id) { return ApiResult.ok(svc.submitOut(id)); }

    @PostMapping("/api/store/dept/out/{id}/withdraw")
    @PreAuthorize("hasAuthority('store:dept:edit')")
    @Audited(action = "WITHDRAW", module = "STORE", targetType = "STORE_DOUT")
    public ApiResult<DocDetail> withdrawOut(@PathVariable Long id) { return ApiResult.ok(svc.withdrawOut(id)); }

    @PostMapping("/api/store/dept/out/{id}/cancel")
    @PreAuthorize("hasAuthority('store:dept:edit')")
    @Audited(action = "VOID", module = "STORE", targetType = "STORE_DOUT")
    public ApiResult<DocDetail> cancelOut(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(svc.cancelOut(id, b.reason())); }

    @PostMapping("/api/store/dept/out/{id}/review")
    @PreAuthorize("hasAuthority('store:dept:review')")
    @Audited(action = "REVIEW_DOC", module = "STORE", targetType = "STORE_DOUT")
    public ApiResult<DocDetail> reviewOut(@PathVariable Long id) { return ApiResult.ok(svc.reviewOut(id)); }

    @PostMapping("/api/store/dept/out/{id}/reject")
    @PreAuthorize("hasAuthority('store:dept:review')")
    @Audited(action = "REJECT", module = "STORE", targetType = "STORE_DOUT")
    public ApiResult<DocDetail> rejectOut(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(svc.rejectOut(id, b.reason())); }

    @PostMapping("/api/store/dept/ret/{id}/receive")
    @PreAuthorize("hasAuthority('store:dept:edit')")
    @Audited(action = "RECEIVE", module = "STORE", targetType = "STORE_DRET")
    public ApiResult<DocDetail> receiveRet(@PathVariable Long id) { return ApiResult.ok(svc.receiveRet(id)); }

    @PostMapping("/api/store/dept/ret/{id}/refuse")
    @PreAuthorize("hasAuthority('store:dept:edit')")
    @Audited(action = "REFUSE", module = "STORE", targetType = "STORE_DRET")
    public ApiResult<DocDetail> refuseRet(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(svc.refuseRet(id, b.reason())); }

    @GetMapping("/api/store/consume")
    @PreAuthorize("hasAuthority('store:consume')")
    public ApiResult<ConsumeReport> consumption(@RequestParam(required = false) Long storeId, @RequestParam(required = false) Long deptId,
                                                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(svc.consumption(storeId, deptId, from, to));
    }

    @GetMapping("/api/store/consume/stores")
    @PreAuthorize("hasAuthority('store:consume')")
    public ApiResult<List<StoreAccess.StoreVO>> consumeStores() { return ApiResult.ok(svc.consumeStores()); }

    @GetMapping("/api/store/consume/export")
    @PreAuthorize("hasAuthority('store:consume')")
    public org.springframework.http.ResponseEntity<byte[]> consumptionExport(@RequestParam(required = false) Long storeId, @RequestParam(required = false) Long deptId,
                                                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        ConsumeReport r = svc.consumption(storeId, deptId, from, to);
        return StoreStockOpsController.xlsx(export.xlsx(r), export.fileName(r));
    }

    // ================================================================ 两侧共用

    @GetMapping("/api/store/dept/reqs/{id}")
    @PreAuthorize("hasAuthority('store:dept') or hasAuthority('material:req')")
    public ApiResult<ReqDetail> req(@PathVariable Long id) { return ApiResult.ok(svc.reqDetail(id)); }

    @GetMapping("/api/store/dept/docs/{id}")
    @PreAuthorize("hasAuthority('store:dept') or hasAuthority('material:req')")
    public ApiResult<DocDetail> doc(@PathVariable Long id) { return ApiResult.ok(svc.docDetail(id)); }

    // ================================================================ 科室一侧

    @GetMapping("/api/material/depts")
    @PreAuthorize("hasAuthority('material:req')")
    public ApiResult<List<DeptOption>> myDepts() { return ApiResult.ok(svc.consumers().stream().map(StoreDeptController::opt).toList()); }

    @GetMapping("/api/material/stores")
    @PreAuthorize("hasAuthority('material:req')")
    public ApiResult<List<StoreAccess.StoreVO>> stores() { return ApiResult.ok(svc.stores()); }

    @GetMapping("/api/material/items")
    @PreAuthorize("hasAuthority('material:req:edit')")
    public ApiResult<List<StoreItems.Item>> items(@RequestParam(required = false) String keyword) { return ApiResult.ok(svc.itemOptions(keyword)); }

    @GetMapping("/api/material/todo")
    @PreAuthorize("hasAuthority('material:req')")
    public ApiResult<Map<String, Long>> deptTodo(@RequestParam Long deptId) { return ApiResult.ok(svc.deptTodo(deptId)); }

    @GetMapping("/api/material/reqs")
    @PreAuthorize("hasAuthority('material:req')")
    public ApiResult<PageResult<ReqVO>> deptReqs(PageQuery q, @RequestParam Long deptId, @RequestParam(required = false) String status,
                                                 @RequestParam(required = false) String keyword,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(svc.reqPage(q, null, deptId, status, keyword, from, to));
    }

    @PostMapping("/api/material/reqs")
    @PreAuthorize("hasAuthority('material:req:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "STORE_DREQ")
    public ApiResult<ReqVO> createReq(@RequestBody ReqForm f) { return ApiResult.ok(svc.createReq(f)); }

    @PutMapping("/api/material/reqs/{id}")
    @PreAuthorize("hasAuthority('material:req:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "STORE_DREQ")
    public ApiResult<ReqVO> updateReq(@PathVariable Long id, @RequestBody ReqForm f) { return ApiResult.ok(svc.updateReq(id, f)); }

    @PostMapping("/api/material/reqs/{id}/submit")
    @PreAuthorize("hasAuthority('material:req:edit')")
    @Audited(action = "SUBMIT", module = "STORE", targetType = "STORE_DREQ")
    public ApiResult<ReqVO> submitReq(@PathVariable Long id) { return ApiResult.ok(svc.submitReq(id)); }

    @PostMapping("/api/material/reqs/{id}/withdraw")
    @PreAuthorize("hasAuthority('material:req:edit')")
    @Audited(action = "WITHDRAW", module = "STORE", targetType = "STORE_DREQ")
    public ApiResult<ReqVO> withdrawReq(@PathVariable Long id) { return ApiResult.ok(svc.withdrawReq(id)); }

    @PostMapping("/api/material/reqs/{id}/cancel")
    @PreAuthorize("hasAuthority('material:req:edit')")
    @Audited(action = "VOID", module = "STORE", targetType = "STORE_DREQ")
    public ApiResult<ReqVO> cancelReq(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(svc.cancelReq(id, b.reason())); }

    @GetMapping("/api/material/docs")
    @PreAuthorize("hasAuthority('material:req')")
    public ApiResult<PageResult<DocVO>> deptDocs(PageQuery q, @RequestParam Long deptId, @RequestParam(required = false) String docType,
                                                 @RequestParam(required = false) String status, @RequestParam(required = false) String keyword,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(svc.docPage(q, docType, null, deptId, status, keyword, from, to));
    }

    @PostMapping("/api/material/out/{id}/receive")
    @PreAuthorize("hasAuthority('material:req:edit')")
    @Audited(action = "RECEIVE", module = "STORE", targetType = "STORE_DOUT")
    public ApiResult<DocDetail> receiveOut(@PathVariable Long id) { return ApiResult.ok(svc.receiveOut(id)); }

    @PostMapping("/api/material/out/{id}/refuse")
    @PreAuthorize("hasAuthority('material:req:edit')")
    @Audited(action = "REFUSE", module = "STORE", targetType = "STORE_DOUT")
    public ApiResult<DocDetail> refuseOut(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(svc.refuseOut(id, b.reason())); }

    @GetMapping("/api/material/returnable")
    @PreAuthorize("hasAuthority('material:req:edit')")
    public ApiResult<List<Returnable>> returnable(@RequestParam Long deptId, @RequestParam(required = false) String keyword) {
        return ApiResult.ok(svc.returnable(deptId, keyword));
    }

    @PostMapping("/api/material/ret")
    @PreAuthorize("hasAuthority('material:req:edit')")
    @Audited(action = "CREATE", module = "STORE", targetType = "STORE_DRET")
    public ApiResult<DocDetail> createRet(@RequestBody RetForm f) { return ApiResult.ok(svc.createRet(f)); }

    @PutMapping("/api/material/ret/{id}")
    @PreAuthorize("hasAuthority('material:req:edit')")
    @Audited(action = "UPDATE", module = "STORE", targetType = "STORE_DRET")
    public ApiResult<DocDetail> updateRet(@PathVariable Long id, @RequestBody RetForm f) { return ApiResult.ok(svc.updateRet(id, f)); }

    @PostMapping("/api/material/ret/{id}/submit")
    @PreAuthorize("hasAuthority('material:req:edit')")
    @Audited(action = "SUBMIT", module = "STORE", targetType = "STORE_DRET")
    public ApiResult<DocDetail> submitRet(@PathVariable Long id) { return ApiResult.ok(svc.submitRet(id)); }

    @PostMapping("/api/material/ret/{id}/cancel")
    @PreAuthorize("hasAuthority('material:req:edit')")
    @Audited(action = "VOID", module = "STORE", targetType = "STORE_DRET")
    public ApiResult<DocDetail> cancelRet(@PathVariable Long id, @RequestBody ReasonBody b) { return ApiResult.ok(svc.cancelRet(id, b.reason())); }

    private static DeptOption opt(Dept d) { return new DeptOption(d.getId(), d.getCode(), d.getName(), d.getNameEn(), d.getUnitType()); }
}
