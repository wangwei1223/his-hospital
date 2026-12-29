package com.his.system.web;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.api.ApiResult;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.entity.Role;
import com.his.system.mapper.RoleMapper;
import com.his.system.service.AuthService;
import com.his.system.service.MenuNode;
import com.his.system.service.PermissionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService auth;
    private final PermissionService permissions;
    private final RoleMapper roles;
    private final com.his.system.service.MfaService mfa;

    public AuthController(AuthService auth, PermissionService permissions, RoleMapper roles, com.his.system.service.MfaService mfa) {
        this.mfa = mfa;
        this.auth = auth;
        this.permissions = permissions;
        this.roles = roles;
    }

    public record LoginForm(@NotBlank String username, @NotBlank String password) {}
    public record PasswordForm(@NotBlank String oldPassword, @NotBlank String newPassword) {}
    public record LocaleForm(@NotBlank String locale) {}
    public record MfaLoginForm(@NotBlank String ticket, @NotBlank String code) {}
    public record MfaCodeForm(@NotBlank String code) {}
    public record MfaSetupForm(@NotBlank String password) {}
    public record RoleName(String code, String name, String nameEn) {}
    public record Me(Long userId, String username, String displayName, Long staffId, Set<String> roles,
                     List<RoleName> roleNames, Set<String> roleKinds, Set<String> permissions, Set<Long> scopeDeptIds, String locale,
                     boolean mustChangePassword, List<MenuNode> menus, boolean mustEnrollMfa) {}

    @PostMapping("/login")
    public ApiResult<AuthService.LoginResult> login(@Valid @RequestBody LoginForm f) {
        return ApiResult.ok(auth.login(f.username(), f.password()));
    }

    /** 登录第二步：动态码或恢复码（登录审计由 AuthService 记录）。 */
    @PostMapping("/login/mfa")
    public ApiResult<AuthService.LoginResult> loginMfa(@Valid @RequestBody MfaLoginForm f) {
        return ApiResult.ok(auth.loginMfa(f.ticket(), f.code()));
    }

    // ---- 本人的双因素认证设置（审计由 MfaService 记录，避免把密钥、恢复码写进审计）

    @GetMapping("/mfa")
    public ApiResult<com.his.system.service.MfaService.Status> mfaStatus() { return ApiResult.ok(mfa.status()); }

    @PostMapping("/mfa/setup")
    public ApiResult<com.his.system.service.MfaService.Setup> mfaSetup(@Valid @RequestBody MfaSetupForm f) {
        return ApiResult.ok(mfa.setup(f.password()));
    }

    @PostMapping("/mfa/enable")
    public ApiResult<com.his.system.service.MfaService.RecoveryCodes> mfaEnable(@Valid @RequestBody MfaCodeForm f) {
        return ApiResult.ok(mfa.enable(f.code()));
    }

    @PostMapping("/mfa/recovery")
    public ApiResult<com.his.system.service.MfaService.RecoveryCodes> mfaRecovery(@Valid @RequestBody MfaCodeForm f) {
        return ApiResult.ok(mfa.regenerate(f.code()));
    }

    @PostMapping("/logout")
    public ApiResult<Void> logout() {
        auth.logout();
        return ApiResult.ok();
    }

    @GetMapping("/me")
    public ApiResult<Me> me() {
        SessionUser u = CurrentUser.get();
        boolean restricted = u.mustChangePassword() || u.mustEnrollMfa();
        List<MenuNode> menus = restricted ? List.of() : permissions.menuTree(u.permissions());
        List<RoleName> names = u.roleCodes().isEmpty() ? List.of() : roles.selectList(new LambdaQueryWrapper<Role>()
                        .in(Role::getCode, u.roleCodes()).orderByAsc(Role::getId))
                .stream().map(r -> new RoleName(r.getCode(), r.getName(), r.getNameEn())).toList();
        return ApiResult.ok(new Me(u.userId(), u.username(), u.displayName(), u.staffId(), u.roleCodes(),
                names, u.roleKinds(), restricted ? Set.of() : u.permissions(), u.scopeDeptIds(), u.locale(),
                u.mustChangePassword(), menus, u.mustEnrollMfa()));
    }

    @PostMapping("/password")
    public ApiResult<Void> changePassword(@Valid @RequestBody PasswordForm f) {
        auth.changePassword(f.oldPassword(), f.newPassword());
        return ApiResult.ok();
    }

    @PutMapping("/locale")
    public ApiResult<Void> locale(@Valid @RequestBody LocaleForm f) {
        auth.changeLocale(f.locale());
        return ApiResult.ok();
    }
}
