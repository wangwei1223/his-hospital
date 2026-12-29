package com.his.integrity;

import com.his.audit.AuditChainService;
import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 完整性校验（审计管理员）与单据封签状态（业务界面显示标记）。 */
@RestController
@RequestMapping("/api/integrity")
public class IntegrityController {
    private final IntegrityService service;
    private final SealService seals;
    private final AuditChainService chain;

    public IntegrityController(IntegrityService service, SealService seals, AuditChainService chain) {
        this.service = service; this.seals = seals; this.chain = chain;
    }

    @PostMapping("/check")
    @PreAuthorize("hasAuthority('audit:integrity')")
    @Audited(action = "INTEGRITY_CHECK_RUN", module = "INTEGRITY")
    public ApiResult<IntegrityService.CheckResult> check() {
        return ApiResult.ok(service.check(IntegrityEntities.CheckRun.MANUAL));
    }

    @GetMapping("/runs")
    @PreAuthorize("hasAuthority('audit:integrity')")
    public ApiResult<List<IntegrityService.RunRow>> runs(@RequestParam(defaultValue = "30") int limit) {
        return ApiResult.ok(service.recentRuns(limit));
    }

    @GetMapping("/retention")
    @PreAuthorize("hasAuthority('audit:integrity') or hasAuthority('audit:log')")
    public ApiResult<AuditChainService.Retention> retention() {
        return ApiResult.ok(chain.retention());
    }

    /** 单张单据的封签状态（只返回状态，不含内容），供结算、病历界面显示防篡改标记。 */
    @GetMapping("/status")
    @PreAuthorize("hasAuthority('ROLE_USER')")
    public ApiResult<SealService.Status> status(@RequestParam String type, @RequestParam Long id) {
        return ApiResult.ok(seals.status(type, id));
    }
}
