package com.his.billing;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.security.CurrentUser;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 门诊收费（窗口）与诊间结算（医生站）：待缴费明细、生成结算单。只有诊间结算权限的医生只能为自己能看的就诊收费。 */
@RestController
@RequestMapping("/api/billing/outpatient")
@PreAuthorize("hasAnyAuthority('opd:charge','opd:clinic:settle')")
public class OutpatientChargeController {
    private final OutpatientChargeService service;
    private final VisitBillingProvider visits;

    public OutpatientChargeController(OutpatientChargeService service, VisitBillingProvider visits) { this.service = service; this.visits = visits; }

    @GetMapping("/settings")
    public ApiResult<OutpatientChargeService.ChargeSettings> settings() { return ApiResult.ok(service.settings()); }

    @GetMapping("/pending")
    public ApiResult<List<OutpatientChargeService.VisitGroup>> pending(@RequestParam Long patientId, @RequestParam(required = false) Long visitId) {
        if (!CurrentUser.get().has("opd:charge")) {
            if (visitId == null) throw new com.his.common.exception.BizException("error.validation", "visitId");
            visits.checkPointOfCare(visitId);
        }
        return ApiResult.ok(service.pending(patientId, visitId));
    }

    @PostMapping("/settlements")
    @Audited(action = "CREATE_BILL", module = "BILLING", targetType = "SETTLEMENT")
    public ApiResult<SettlementService.SettlementVO> create(@RequestBody OutpatientChargeService.CreateForm f) {
        if (!CurrentUser.get().has("opd:charge")) visits.checkPointOfCare(f.visitId());
        return ApiResult.ok(service.create(f));
    }
}
