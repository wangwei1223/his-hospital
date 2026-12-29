package com.his.print;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/print")
public class PrintController {
    private final PrintTemplateService s;
    public PrintController(PrintTemplateService s) { this.s = s; }

    public record CopyForm(String code, String name) {}
    public record PrintLog(String bizType, String bizId, Long templateId, Integer copies) {}

    // ---------- 打印（所有登录用户） ----------
    /** 取打印模板：code 优先，否则取单据类型的默认模板。 */
    @GetMapping("/resolve")
    public ApiResult<PrintTemplate> resolve(@RequestParam(required = false) String bizType, @RequestParam(required = false) String code) {
        return ApiResult.ok(s.resolve(bizType, code));
    }

    /** 记录打印操作（审计）：打印含患者信息的单据须留痕。 */
    @PostMapping("/log")
    @Audited(action = "PRINT", module = "PRINT", targetType = "DOCUMENT")
    public ApiResult<String> log(@RequestBody PrintLog f) {
        return ApiResult.ok(f.bizType() + ":" + (f.bizId() == null ? "" : f.bizId()));
    }

    /** 可选模板（打印时切换）。 */
    @GetMapping("/options")
    public ApiResult<List<PrintTemplate>> options(@RequestParam String bizType) { return ApiResult.ok(s.list(bizType, true)); }

    // ---------- 模板维护（系统管理员） ----------
    @GetMapping("/templates") @PreAuthorize("hasAuthority('system:print')")
    public ApiResult<List<PrintTemplate>> list(@RequestParam(required = false) String bizType) { return ApiResult.ok(s.list(bizType, false)); }

    @GetMapping("/templates/{id}") @PreAuthorize("hasAuthority('system:print')")
    public ApiResult<PrintTemplate> get(@PathVariable Long id) { return ApiResult.ok(s.get(id)); }

    @PostMapping("/templates") @PreAuthorize("hasAuthority('system:print')")
    @Audited(action = "CREATE", module = "PRINT", targetType = "PRINT_TEMPLATE")
    public ApiResult<PrintTemplate> create(@RequestBody PrintTemplate f) { return ApiResult.ok(s.create(f)); }

    @PostMapping("/templates/{id}/copy") @PreAuthorize("hasAuthority('system:print')")
    @Audited(action = "CREATE", module = "PRINT", targetType = "PRINT_TEMPLATE")
    public ApiResult<PrintTemplate> copy(@PathVariable Long id, @RequestBody CopyForm f) { return ApiResult.ok(s.copy(id, f.code(), f.name())); }

    @PutMapping("/templates/{id}") @PreAuthorize("hasAuthority('system:print')")
    @Audited(action = "UPDATE", module = "PRINT", targetType = "PRINT_TEMPLATE")
    public ApiResult<PrintTemplate> updateMeta(@PathVariable Long id, @RequestBody PrintTemplate f) { return ApiResult.ok(s.updateMeta(id, f)); }

    @PutMapping("/templates/{id}/layout") @PreAuthorize("hasAuthority('system:print')")
    @Audited(action = "SAVE_LAYOUT", module = "PRINT", targetType = "PRINT_TEMPLATE")
    public ApiResult<PrintTemplate> saveLayout(@PathVariable Long id, @RequestBody PrintTemplate f) { return ApiResult.ok(s.saveLayout(id, f)); }

    @GetMapping("/templates/{id}/history") @PreAuthorize("hasAuthority('system:print')")
    public ApiResult<List<PrintTemplateHistory>> history(@PathVariable Long id) { return ApiResult.ok(s.history(id)); }

    @PostMapping("/templates/{id}/history/{historyId}/restore") @PreAuthorize("hasAuthority('system:print')")
    @Audited(action = "RESTORE", module = "PRINT", targetType = "PRINT_TEMPLATE")
    public ApiResult<PrintTemplate> restore(@PathVariable Long id, @PathVariable Long historyId) { return ApiResult.ok(s.restore(id, historyId)); }

    @PostMapping("/templates/{id}/default") @PreAuthorize("hasAuthority('system:print')")
    @Audited(action = "SET_DEFAULT", module = "PRINT", targetType = "PRINT_TEMPLATE")
    public ApiResult<Void> setDefault(@PathVariable Long id) { s.setDefault(id); return ApiResult.ok(); }

    @PostMapping("/templates/{id}/status/{status}") @PreAuthorize("hasAuthority('system:print')")
    @Audited(action = "SET_STATUS", module = "PRINT", targetType = "PRINT_TEMPLATE")
    public ApiResult<Void> status(@PathVariable Long id, @PathVariable int status) { s.setStatus(id, status); return ApiResult.ok(); }
}
