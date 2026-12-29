package com.his.system.web;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.system.entity.Role;
import com.his.system.service.MenuNode;
import com.his.system.service.PermissionService;
import com.his.system.service.RoleService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/system/roles")
public class RoleController {
    private final RoleService service;
    private final PermissionService permissions;

    public RoleController(RoleService service, PermissionService permissions) {
        this.service = service;
        this.permissions = permissions;
    }

    public record RoleForm(@NotBlank String code, @NotBlank String name, String nameEn, String remark, Integer status) {}
    public record PermForm(@NotNull List<String> codes) {}

    /** 角色列表：系统管理员维护角色，安全管理员授权时也需要读取。 */
    @GetMapping
    @PreAuthorize("hasAnyAuthority('system:role','security:grant')")
    public ApiResult<List<Role>> list() { return ApiResult.ok(service.list()); }

    @GetMapping("/{id}/permissions")
    @PreAuthorize("hasAuthority('system:role')")
    public ApiResult<List<String>> perms(@PathVariable Long id) { return ApiResult.ok(service.permissionsOf(id)); }

    @GetMapping("/permission-tree")
    @PreAuthorize("hasAuthority('system:role')")
    public ApiResult<List<MenuNode>> tree() { return ApiResult.ok(permissions.grantableTree(Role.BUSINESS)); }

    @PostMapping
    @PreAuthorize("hasAuthority('system:role')")
    @Audited(action = "CREATE", module = "SYSTEM", targetType = "ROLE")
    public ApiResult<Role> create(@Valid @RequestBody RoleForm f) {
        return ApiResult.ok(service.create(f.code(), f.name(), f.nameEn(), f.remark()));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('system:role')")
    @Audited(action = "UPDATE", module = "SYSTEM", targetType = "ROLE")
    public ApiResult<Void> update(@PathVariable Long id, @Valid @RequestBody RoleForm f) {
        service.update(id, f.name(), f.nameEn(), f.remark(), f.status());
        return ApiResult.ok();
    }

    @PutMapping("/{id}/permissions")
    @PreAuthorize("hasAuthority('system:role')")
    @Audited(action = "SET_PERMISSIONS", module = "SYSTEM", targetType = "ROLE")
    public ApiResult<Void> setPerms(@PathVariable Long id, @Valid @RequestBody PermForm f) {
        service.setPermissions(id, f.codes());
        return ApiResult.ok();
    }
}
