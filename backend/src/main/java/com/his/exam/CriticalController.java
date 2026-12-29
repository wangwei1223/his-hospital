package com.his.exam;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.exam.CriticalService.CriticalVO;
import com.his.exam.CriticalService.HandleForm;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** 危急值（EXM-04）：本人待处理提醒、医生处理、护士知晓、危急值登记本。 */
@RestController
@RequestMapping("/api/exam/critical")
public class CriticalController {
    private final CriticalService service;

    public CriticalController(CriticalService service) { this.service = service; }

    /** 弹窗轮询：开单医生待处理、病区护士未知晓、科室主任的超时提醒。 */
    @GetMapping("/mine")
    @PreAuthorize("hasAuthority('exam:critical')")
    public ApiResult<List<CriticalVO>> mine() { return ApiResult.ok(service.mine()); }

    @GetMapping
    @PreAuthorize("hasAuthority('exam:critical')")
    public ApiResult<PageResult<CriticalVO>> page(PageQuery q, @RequestParam(required = false) String status,
                                                  @RequestParam(required = false) Boolean overdue,
                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                  @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                  @RequestParam(required = false) String keyword) {
        return ApiResult.ok(service.page(q, status, overdue, from, to, keyword));
    }

    @PostMapping("/{id}/handle")
    @PreAuthorize("hasAuthority('exam:critical:handle')")
    @Audited(action = "HANDLE", module = "EXAM", targetType = "CRITICAL")
    public ApiResult<CriticalVO> handle(@PathVariable Long id, @RequestBody HandleForm f) { return ApiResult.ok(service.handle(id, f)); }

    @PostMapping("/{id}/read")
    @PreAuthorize("hasAuthority('exam:critical')")
    @Audited(action = "READ", module = "EXAM", targetType = "CRITICAL")
    public ApiResult<CriticalVO> read(@PathVariable Long id) { return ApiResult.ok(service.nurseRead(id)); }
}
