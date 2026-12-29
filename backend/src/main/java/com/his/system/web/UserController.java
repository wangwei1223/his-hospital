package com.his.system.web;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.system.mapper.UserQueryMapper.UserRow;
import com.his.system.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/system/users")
@PreAuthorize("hasAuthority('system:user')")
public class UserController {
    private final UserService service;
    public UserController(UserService service) { this.service = service; }

    public record CreateForm(@NotBlank String username, @NotBlank String displayName, Long staffId,
                             @NotBlank String initialPassword) {}
    public record UpdateForm(@NotBlank String displayName, Long staffId) {}
    public record PasswordForm(@NotBlank String newPassword) {}
    public record Created(Long id) {}

    @GetMapping
    public ApiResult<PageResult<UserRow>> page(PageQuery q, @RequestParam(required = false) String keyword,
                                               @RequestParam(required = false) String status) {
        return ApiResult.ok(service.page(q, keyword, status));
    }

    @PostMapping
    @Audited(action = "CREATE", module = "SYSTEM", targetType = "USER")
    public ApiResult<Created> create(@Valid @RequestBody CreateForm f) {
        return ApiResult.ok(new Created(service.create(f.username(), f.displayName(), f.staffId(), f.initialPassword()).getId()));
    }

    @PutMapping("/{id}")
    @Audited(action = "UPDATE", module = "SYSTEM", targetType = "USER")
    public ApiResult<Void> update(@PathVariable Long id, @Valid @RequestBody UpdateForm f) {
        service.update(id, f.displayName(), f.staffId());
        return ApiResult.ok();
    }

    @PostMapping("/{id}/disable")
    @Audited(action = "DISABLE", module = "SYSTEM", targetType = "USER")
    public ApiResult<Void> disable(@PathVariable Long id) {
        service.setEnabled(id, false);
        return ApiResult.ok();
    }

    @PostMapping("/{id}/enable")
    @Audited(action = "ENABLE", module = "SYSTEM", targetType = "USER")
    public ApiResult<Void> enable(@PathVariable Long id) {
        service.setEnabled(id, true);
        return ApiResult.ok();
    }

    @PostMapping("/{id}/reset-password")
    @Audited(action = "RESET_PASSWORD", module = "SYSTEM", targetType = "USER")
    public ApiResult<Void> resetPassword(@PathVariable Long id, @Valid @RequestBody PasswordForm f) {
        service.resetPassword(id, f.newPassword());
        return ApiResult.ok();
    }
}
