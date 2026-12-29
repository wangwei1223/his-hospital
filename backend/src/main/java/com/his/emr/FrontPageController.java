package com.his.emr;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.emr.FrontPageService.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** 住院病案首页（EMR-07）：医生填写提交（emr:write），病案室编码审核（emr:coding），质控员可查阅（emr:qc）。 */
@RestController
@RequestMapping("/api/emr/front-pages")
public class FrontPageController {
    private static final String READ = "hasAnyAuthority('emr:write','emr:coding','emr:qc','emr:finalqc','emr:archive')";
    private static final String EDIT = "hasAnyAuthority('emr:write','emr:coding')";
    private final FrontPageService s;

    public FrontPageController(FrontPageService s) { this.s = s; }

    @GetMapping("/admission/{admissionId}")
    @PreAuthorize(READ)
    public ApiResult<PageVO> byAdmission(@PathVariable Long admissionId) { return ApiResult.ok(s.byAdmission(admissionId)); }

    @PostMapping("/admission/{admissionId}")
    @PreAuthorize("hasAuthority('emr:write')")
    @Audited(action = "FP_CREATE", module = "EMR", targetType = "EMR_FRONT_PAGE")
    public ApiResult<PageVO> create(@PathVariable Long admissionId) { return ApiResult.ok(s.create(admissionId)); }

    @GetMapping("/worklist")
    @PreAuthorize("hasAuthority('emr:coding')")
    public ApiResult<Worklist> worklist(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                        @RequestParam(required = false) Long deptId, @RequestParam(required = false) String keyword,
                                        @RequestParam(required = false) String status) {
        return ApiResult.ok(s.worklist(from, to, deptId, keyword, status));
    }

    @GetMapping("/{id}")
    @PreAuthorize(READ)
    public ApiResult<PageVO> get(@PathVariable Long id) { return ApiResult.ok(s.get(id)); }

    /** 打印数据：有 patient:sensitive 权限时含敏感字段明文（记审计） */
    @GetMapping("/{id}/print")
    @PreAuthorize(READ)
    public ApiResult<PageVO> print(@PathVariable Long id) { return ApiResult.ok(s.forPrint(id)); }

    @PutMapping("/{id}")
    @PreAuthorize(EDIT)
    @Audited(action = "FP_SAVE", module = "EMR", targetType = "EMR_FRONT_PAGE")
    public ApiResult<PageVO> save(@PathVariable Long id, @RequestBody SaveForm f) { return ApiResult.ok(s.save(id, f)); }

    @PostMapping("/{id}/refresh")
    @PreAuthorize("hasAuthority('emr:write')")
    @Audited(action = "FP_REFRESH", module = "EMR", targetType = "EMR_FRONT_PAGE")
    public ApiResult<PageVO> refresh(@PathVariable Long id) { return ApiResult.ok(s.refresh(id)); }

    @PostMapping("/{id}/check")
    @PreAuthorize(EDIT)
    public ApiResult<List<Issue>> check(@PathVariable Long id) { return ApiResult.ok(s.check(id)); }

    @PostMapping("/{id}/submit")
    @PreAuthorize("hasAuthority('emr:write')")
    @Audited(action = "FP_SUBMIT", module = "EMR", targetType = "EMR_FRONT_PAGE")
    public ApiResult<ActionResult> submit(@PathVariable Long id, @RequestBody(required = false) SaveForm f) { return ApiResult.ok(s.submit(id, f)); }

    @PostMapping("/{id}/code")
    @PreAuthorize("hasAuthority('emr:coding')")
    @Audited(action = "FP_CODE", module = "EMR", targetType = "EMR_FRONT_PAGE")
    public ApiResult<ActionResult> code(@PathVariable Long id, @RequestBody(required = false) SaveForm f) { return ApiResult.ok(s.code(id, f)); }

    @PostMapping("/{id}/return")
    @PreAuthorize("hasAuthority('emr:coding')")
    @Audited(action = "FP_RETURN", module = "EMR", targetType = "EMR_FRONT_PAGE")
    public ApiResult<PageVO> returnToDoctor(@PathVariable Long id, @RequestBody ReasonForm f) { return ApiResult.ok(s.returnToDoctor(id, f)); }

    @PostMapping("/{id}/reopen")
    @PreAuthorize("hasAuthority('emr:coding')")
    @Audited(action = "FP_REOPEN", module = "EMR", targetType = "EMR_FRONT_PAGE")
    public ApiResult<PageVO> reopen(@PathVariable Long id, @RequestBody ReasonForm f) { return ApiResult.ok(s.reopen(id, f)); }
}
