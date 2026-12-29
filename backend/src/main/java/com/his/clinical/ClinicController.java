package com.his.clinical;

import com.his.audit.Audited;
import com.his.clinical.ClinicService.*;
import com.his.clinical.ClinicalEntities.InteractionRule;
import com.his.clinical.InteractionService.InteractionForm;
import com.his.clinical.OrderSetService.OrderSetForm;
import com.his.clinical.OrderSetService.OrderSetVO;
import com.his.common.api.ApiResult;
import com.his.opd.DoctorVisitService;
import com.his.opd.DoctorVisitService.DoctorBoard;
import com.his.opd.DoctorVisitService.VisitContext;
import com.his.opd.QueueService.QueueRow;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** 门诊医生站接口（权限 opd:clinic）与配伍禁忌规则维护（catalog:interaction）。 */
@RestController
public class ClinicController {
    private final DoctorVisitService visits;
    private final ClinicService clinic;
    private final OrderSetService orderSets;
    private final InteractionService interactions;

    public ClinicController(DoctorVisitService visits, ClinicService clinic, OrderSetService orderSets, InteractionService interactions) {
        this.visits = visits; this.clinic = clinic; this.orderSets = orderSets; this.interactions = interactions;
    }

    public record ReasonForm(String reason) {}

    // ------------------------------------------------------------------ 患者列表、叫号、接诊

    @GetMapping("/api/clinic/board")
    @PreAuthorize("hasAuthority('opd:clinic')")
    public ApiResult<DoctorBoard> board(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResult.ok(visits.board(date));
    }

    @PostMapping("/api/clinic/schedules/{id}/call-next")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "CALL", module = "OPD", targetType = "SCHEDULE")
    public ApiResult<QueueRow> callNext(@PathVariable Long id) { return ApiResult.ok(visits.callNext(id)); }

    @PostMapping("/api/clinic/visits/{id}/call")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "CALL", module = "OPD", targetType = "VISIT")
    public ApiResult<QueueRow> call(@PathVariable Long id) { return ApiResult.ok(visits.call(id)); }

    @PostMapping("/api/clinic/visits/{id}/recall")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "RECALL", module = "OPD", targetType = "VISIT")
    public ApiResult<QueueRow> recall(@PathVariable Long id) { return ApiResult.ok(visits.recall(id)); }

    @PostMapping("/api/clinic/visits/{id}/receive")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "RECEIVE", module = "OPD", targetType = "VISIT")
    public ApiResult<VisitContext> receive(@PathVariable Long id) { return ApiResult.ok(visits.receive(id)); }

    @PostMapping("/api/clinic/visits/{id}/finish")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "FINISH", module = "OPD", targetType = "VISIT")
    public ApiResult<FinishResult> finish(@PathVariable Long id) { return ApiResult.ok(clinic.finish(id)); }

    @GetMapping("/api/clinic/visits/{id}")
    @PreAuthorize("hasAuthority('opd:clinic')")
    public ApiResult<Workspace> workspace(@PathVariable Long id) { return ApiResult.ok(clinic.workspace(id)); }

    @GetMapping("/api/clinic/visits/{id}/history")
    @PreAuthorize("hasAuthority('opd:clinic')")
    public ApiResult<List<HistoryVisit>> history(@PathVariable Long id, @RequestParam(defaultValue = "20") int limit) {
        return ApiResult.ok(clinic.history(id, limit));
    }

    // ------------------------------------------------------------------ 诊断

    @PutMapping("/api/clinic/visits/{id}/diagnoses")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "SAVE_DIAGNOSIS", module = "CLINIC", targetType = "VISIT")
    public ApiResult<List<DiagnosisVO>> diagnoses(@PathVariable Long id, @RequestBody List<DiagnosisForm> forms) {
        return ApiResult.ok(clinic.saveDiagnoses(id, forms));
    }

    // ------------------------------------------------------------------ 处方

    @PostMapping("/api/clinic/visits/{id}/prescriptions")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "CREATE", module = "CLINIC", targetType = "PRESCRIPTION")
    public ApiResult<RxVO> createRx(@PathVariable Long id, @RequestBody RxForm f) { return ApiResult.ok(clinic.saveDraft(id, null, f)); }

    @PostMapping("/api/clinic/visits/{id}/prescriptions/check")
    @PreAuthorize("hasAuthority('opd:clinic')")
    public ApiResult<CheckResult> checkRx(@PathVariable Long id, @RequestParam(required = false) Long rxId, @RequestBody RxForm f) {
        return ApiResult.ok(clinic.check(id, rxId, f));
    }

    /** 开方时查发药药房可用库存（最小单位）。 */
    @GetMapping("/api/clinic/drug-stock")
    @PreAuthorize("hasAuthority('opd:clinic')")
    public ApiResult<RxPharmacyHook.Availability> drugStock(@RequestParam(required = false) String rxKind,
                                                            @RequestParam(required = false) java.util.List<String> codes) {
        return ApiResult.ok(clinic.stock(rxKind, codes));
    }

    @GetMapping("/api/clinic/prescriptions/{id}")
    @PreAuthorize("hasAuthority('opd:clinic')")
    public ApiResult<RxVO> rx(@PathVariable Long id) { return ApiResult.ok(clinic.rxView(id)); }

    @PutMapping("/api/clinic/prescriptions/{id}")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "UPDATE", module = "CLINIC", targetType = "PRESCRIPTION")
    public ApiResult<RxVO> updateRx(@PathVariable Long id, @RequestBody RxForm f) { return ApiResult.ok(clinic.updateDraft(id, f)); }

    @DeleteMapping("/api/clinic/prescriptions/{id}")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "DELETE", module = "CLINIC", targetType = "PRESCRIPTION")
    public ApiResult<Void> deleteRx(@PathVariable Long id) { clinic.deleteDraft(id); return ApiResult.ok(); }

    @PostMapping("/api/clinic/prescriptions/{id}/submit")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "SUBMIT_RX", module = "CLINIC", targetType = "PRESCRIPTION")
    public ApiResult<SubmitResult> submitRx(@PathVariable Long id, @RequestBody(required = false) SubmitForm f) {
        return ApiResult.ok(clinic.submit(id, f));
    }

    @PostMapping("/api/clinic/prescriptions/{id}/cancel")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "CANCEL_RX", module = "CLINIC", targetType = "PRESCRIPTION")
    public ApiResult<RxVO> cancelRx(@PathVariable Long id, @RequestBody ReasonForm f) { return ApiResult.ok(clinic.cancelRx(id, f.reason())); }

    // ------------------------------------------------------------------ 检查检验 / 治疗处置

    @PostMapping("/api/clinic/visits/{id}/requests")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "CREATE", module = "CLINIC", targetType = "REQUEST")
    public ApiResult<List<RequestVO>> createRequests(@PathVariable Long id, @RequestBody RequestForm f) {
        return ApiResult.ok(clinic.createRequests(id, f));
    }

    @PostMapping("/api/clinic/requests/{id}/cancel")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "CANCEL_REQUEST", module = "CLINIC", targetType = "REQUEST")
    public ApiResult<RequestVO> cancelRequest(@PathVariable Long id, @RequestBody ReasonForm f) {
        return ApiResult.ok(clinic.cancelRequest(id, f.reason()));
    }

    // ------------------------------------------------------------------ 组套

    @GetMapping("/api/clinic/order-sets")
    @PreAuthorize("hasAuthority('opd:clinic')")
    public ApiResult<List<OrderSetVO>> orderSets(@RequestParam(required = false) String kind, @RequestParam(required = false) String keyword) {
        return ApiResult.ok(orderSets.list(kind, keyword));
    }

    @PostMapping("/api/clinic/order-sets")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "CREATE", module = "CLINIC", targetType = "ORDER_SET")
    public ApiResult<OrderSetVO> createOrderSet(@RequestBody OrderSetForm f) { return ApiResult.ok(orderSets.save(null, f)); }

    @PutMapping("/api/clinic/order-sets/{id}")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "UPDATE", module = "CLINIC", targetType = "ORDER_SET")
    public ApiResult<OrderSetVO> updateOrderSet(@PathVariable Long id, @RequestBody OrderSetForm f) { return ApiResult.ok(orderSets.save(id, f)); }

    @DeleteMapping("/api/clinic/order-sets/{id}")
    @PreAuthorize("hasAuthority('opd:clinic')")
    @Audited(action = "DELETE", module = "CLINIC", targetType = "ORDER_SET")
    public ApiResult<Void> deleteOrderSet(@PathVariable Long id) { orderSets.delete(id); return ApiResult.ok(); }

    // ------------------------------------------------------------------ 配伍禁忌规则

    @GetMapping("/api/rules/interactions")
    @PreAuthorize("hasAuthority('catalog:interaction')")
    public ApiResult<List<InteractionRule>> interactions(@RequestParam(required = false) String keyword,
                                                         @RequestParam(required = false) Integer status) {
        return ApiResult.ok(interactions.list(keyword, status));
    }

    @PostMapping("/api/rules/interactions")
    @PreAuthorize("hasAuthority('catalog:interaction:edit')")
    @Audited(action = "CREATE", module = "CATALOG", targetType = "INTERACTION")
    public ApiResult<InteractionRule> createInteraction(@RequestBody InteractionForm f) { return ApiResult.ok(interactions.save(null, f)); }

    @PutMapping("/api/rules/interactions/{id}")
    @PreAuthorize("hasAuthority('catalog:interaction:edit')")
    @Audited(action = "UPDATE", module = "CATALOG", targetType = "INTERACTION")
    public ApiResult<InteractionRule> updateInteraction(@PathVariable Long id, @RequestBody InteractionForm f) {
        return ApiResult.ok(interactions.save(id, f));
    }

    @PutMapping("/api/rules/interactions/{id}/status/{status}")
    @PreAuthorize("hasAuthority('catalog:interaction:edit')")
    @Audited(action = "SET_STATUS", module = "CATALOG", targetType = "INTERACTION")
    public ApiResult<Void> interactionStatus(@PathVariable Long id, @PathVariable int status) {
        interactions.setStatus(id, status);
        return ApiResult.ok();
    }
}
