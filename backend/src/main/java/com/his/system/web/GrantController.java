package com.his.system.web;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.system.mapper.UserQueryMapper.UserRow;
import com.his.system.service.GrantService;
import com.his.system.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/security/grants")
public class GrantController {
    private final GrantService service;
    private final UserService users;
    private final com.his.system.service.MfaService mfa;

    public GrantController(GrantService service, UserService users, com.his.system.service.MfaService mfa) {
        this.mfa = mfa;
        this.service = service;
        this.users = users;
    }

    public record IdsForm(@NotNull List<Long> ids) {}

    @GetMapping("/users")
    @PreAuthorize("hasAuthority('security:grant')")
    public ApiResult<PageResult<UserRow>> users(PageQuery q, @RequestParam(required = false) String keyword,
                                                @RequestParam(required = false) String status) {
        return ApiResult.ok(users.page(q, keyword, status));
    }

    @GetMapping("/users/{userId}")
    @PreAuthorize("hasAuthority('security:grant')")
    public ApiResult<GrantService.UserGrant> get(@PathVariable Long userId) { return ApiResult.ok(service.get(userId)); }

    @PutMapping("/users/{userId}/roles")
    @PreAuthorize("hasAuthority('security:grant')")
    @Audited(action = "GRANT_ROLES", module = "SECURITY", targetType = "USER")
    public ApiResult<Void> roles(@PathVariable Long userId, @Valid @RequestBody IdsForm f) {
        service.setRoles(userId, f.ids());
        return ApiResult.ok();
    }

    @PutMapping("/users/{userId}/scopes")
    @PreAuthorize("hasAuthority('security:grant')")
    @Audited(action = "GRANT_SCOPES", module = "SECURITY", targetType = "USER")
    public ApiResult<Void> scopes(@PathVariable Long userId, @Valid @RequestBody IdsForm f) {
        service.setScopes(userId, f.ids());
        return ApiResult.ok();
    }

    @PostMapping("/users/{userId}/unlock")
    @PreAuthorize("hasAuthority('security:unlock')")
    @Audited(action = "UNLOCK", module = "SECURITY", targetType = "USER")
    public ApiResult<Void> unlock(@PathVariable Long userId) {
        service.unlock(userId);
        return ApiResult.ok();
    }

    /** 重置双因素认证（手机丢失且恢复码用完时）：下次登录须重新绑定。 */
    @PostMapping("/users/{userId}/mfa/reset")
    @PreAuthorize("hasAuthority('security:mfa:reset')")
    @Audited(action = "MFA_RESET", module = "SECURITY", targetType = "USER")
    public ApiResult<Void> resetMfa(@PathVariable Long userId) {
        mfa.reset(userId);
        return ApiResult.ok();
    }
}
