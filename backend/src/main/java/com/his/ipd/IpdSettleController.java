package com.his.ipd;

import com.his.audit.Audited;
import com.his.billing.SettlementService;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.ipd.AdmissionService.AdmissionVO;
import com.his.ipd.IpdSettleService.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** 出院结算（IPD-14）与结算撤销审批。 */
@RestController
@RequestMapping("/api/ipd/settle")
public class IpdSettleController {
    private static final String SETTLE = "hasAuthority('ipd:settle')";
    private final IpdSettleService service;

    public IpdSettleController(IpdSettleService service) { this.service = service; }

    public record CancelForm(String reason) {}

    @GetMapping
    @PreAuthorize(SETTLE)
    public ApiResult<PageResult<AdmissionVO>> page(PageQuery q, @RequestParam(required = false) String status,
                                                   @RequestParam(required = false) String keyword) {
        return ApiResult.ok(service.page(q, status, keyword));
    }

    @GetMapping("/{id}")
    @PreAuthorize(SETTLE)
    public ApiResult<SettleView> view(@PathVariable Long id) { return ApiResult.ok(service.view(id)); }

    @PostMapping("/{id}/prepare")
    @PreAuthorize(SETTLE)
    @Audited(action = "CREATE", module = "IPD", targetType = "IP_SETTLE")
    public ApiResult<SettleView> prepare(@PathVariable Long id) { return ApiResult.ok(service.prepare(id)); }

    @PostMapping("/{id}/pay")
    @PreAuthorize(SETTLE)
    @Audited(action = "PAY", module = "IPD", targetType = "IP_SETTLE")
    public ApiResult<SettlementService.SettlementVO> pay(@PathVariable Long id, @RequestBody SettlementService.PayForm f) {
        return ApiResult.ok(service.pay(id, f));
    }

    @GetMapping("/{id}/settlements/{settlementId}/refresh")
    @PreAuthorize(SETTLE)
    public ApiResult<SettlementService.SettlementVO> refresh(@PathVariable Long id, @PathVariable Long settlementId) {
        return ApiResult.ok(service.refresh(id, settlementId));
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(SETTLE)
    @Audited(action = "CANCEL", module = "IPD", targetType = "IP_SETTLE")
    public ApiResult<SettleView> cancel(@PathVariable Long id, @RequestBody(required = false) CancelForm f) {
        return ApiResult.ok(service.cancel(id, f == null ? null : f.reason()));
    }

    // ------------------------------------------------------------------ 撤销结算

    @PostMapping("/{id}/undo")
    @PreAuthorize(SETTLE)
    @Audited(action = "CREATE", module = "IPD", targetType = "IP_SETTLE_UNDO")
    public ApiResult<UndoVO> applyUndo(@PathVariable Long id, @RequestBody UndoForm f) { return ApiResult.ok(service.applyUndo(id, f)); }

    @GetMapping("/undo")
    @PreAuthorize("hasAnyAuthority('ipd:settle','ipd:settle:approve')")
    public ApiResult<List<UndoVO>> undoList(@RequestParam(required = false) String status,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(service.undoList(status, from, to));
    }

    @PostMapping("/undo/{undoId}/approve")
    @PreAuthorize("hasAuthority('ipd:settle:approve')")
    @Audited(action = "APPROVE", module = "IPD", targetType = "IP_SETTLE_UNDO")
    public ApiResult<UndoVO> approve(@PathVariable Long undoId, @RequestBody ApproveForm f) { return ApiResult.ok(service.approveUndo(undoId, f)); }

    @PostMapping("/undo/{undoId}/cancel")
    @PreAuthorize(SETTLE)
    @Audited(action = "CANCEL", module = "IPD", targetType = "IP_SETTLE_UNDO")
    public ApiResult<UndoVO> cancelUndo(@PathVariable Long undoId) { return ApiResult.ok(service.cancelUndo(undoId)); }

    @PostMapping("/undo/{undoId}/execute")
    @PreAuthorize(SETTLE)
    @Audited(action = "EXECUTE", module = "IPD", targetType = "IP_SETTLE_UNDO")
    public ApiResult<UndoVO> executeUndo(@PathVariable Long undoId) { return ApiResult.ok(service.executeUndo(undoId)); }
}
