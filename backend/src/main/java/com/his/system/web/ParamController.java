package com.his.system.web;

import com.his.audit.AuditService;
import com.his.common.api.ApiResult;
import com.his.common.exception.BizException;
import com.his.security.CurrentUser;
import com.his.system.entity.Param;
import com.his.system.service.ParamService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 系统参数：SECURITY 类由安全管理员维护，其余由系统管理员维护。 */
@RestController
@RequestMapping("/api/system/params")
public class ParamController {
    private final ParamService service;
    private final AuditService audit;

    public ParamController(ParamService service, AuditService audit) {
        this.service = service;
        this.audit = audit;
    }

    public record ValueForm(@NotNull String value) {}

    @GetMapping
    public ApiResult<List<Param>> list(@RequestParam String category) {
        if (category.isBlank()) throw new BizException("error.validation", "category");
        // 可逗号分隔多个分类：逐个校验权限（安全参数须安全策略权限）
        for (String c : category.split(",")) requireFor(c.trim());
        return ApiResult.ok(service.list(category));
    }

    @PutMapping("/{key}")
    public ApiResult<Void> update(@PathVariable String key, @Valid @RequestBody ValueForm f) {
        Param p = service.find(key);
        requireFor(p.getCategory());
        String old = p.getParamValue();
        service.update(key, f.value());
        audit.record("UPDATE", "SYSTEM", "PARAM", key, old + " -> " + f.value(), true, null);
        return ApiResult.ok();
    }

    private static void requireFor(String category) {
        String perm = ParamService.SECURITY.equals(category) ? "security:policy" : "system:param";
        if (!CurrentUser.get().has(perm)) throw new BizException(HttpStatus.FORBIDDEN, "error.forbidden");
    }
}
