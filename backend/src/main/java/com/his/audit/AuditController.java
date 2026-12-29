package com.his.audit;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

/** 审计日志只读查询（审计管理员）。系统不提供修改、删除接口。 */
@RestController
@RequestMapping("/api/audit/logs")
@PreAuthorize("hasAuthority('audit:log')")
public class AuditController {
    private final AuditLogMapper mapper;
    public AuditController(AuditLogMapper mapper) { this.mapper = mapper; }

    @GetMapping
    public ApiResult<PageResult<AuditLog>> page(PageQuery q,
            @RequestParam(required = false) String username,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) Integer success,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        var w = new LambdaQueryWrapper<AuditLog>()
                .like(username != null && !username.isBlank(), AuditLog::getUsername, username)
                .eq(action != null && !action.isBlank(), AuditLog::getAction, action)
                .eq(module != null && !module.isBlank(), AuditLog::getModule, module)
                .eq(success != null, AuditLog::getSuccess, success)
                .ge(from != null, AuditLog::getCreatedAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, AuditLog::getCreatedAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .orderByDesc(AuditLog::getCreatedAt);
        return ApiResult.ok(PageResult.of(mapper.selectPage(q.toPage(), w)));
    }
}
