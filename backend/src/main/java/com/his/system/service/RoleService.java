package com.his.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.security.SessionStore;
import com.his.system.entity.Permission;
import com.his.system.entity.Role;
import com.his.system.mapper.GrantMapper;
import com.his.system.mapper.RoleMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 角色定义与角色权限（系统管理员）。三员内置角色不可修改。 */
@Service
public class RoleService {
    private final RoleMapper roles;
    private final GrantMapper grants;
    private final PermissionService permissions;
    private final SessionStore sessions;

    public RoleService(RoleMapper roles, GrantMapper grants, PermissionService permissions, SessionStore sessions) {
        this.roles = roles; this.grants = grants; this.permissions = permissions; this.sessions = sessions;
    }

    public List<Role> list() {
        return roles.selectList(new LambdaQueryWrapper<Role>().orderByAsc(Role::getId));
    }

    public Role get(Long id) {
        Role r = roles.selectById(id);
        if (r == null) throw BizException.notFound("role");
        return r;
    }

    public List<String> permissionsOf(Long id) { return grants.selectRolePerms(get(id).getId()); }

    @Transactional
    public Role create(String code, String name, String nameEn, String remark) {
        String c = code.trim().toUpperCase();
        if (!c.matches("[A-Z][A-Z0-9_]{1,49}")) throw new BizException("role.invalidCode");
        if (roles.exists(new LambdaQueryWrapper<Role>().eq(Role::getCode, c))) throw new BizException("role.codeTaken", c);
        Role r = new Role();
        r.setCode(c);
        r.setName(name.trim());
        r.setNameEn(nameEn);
        r.setRemark(remark);
        r.setRoleKind(Role.BUSINESS);   // 新建角色一律为业务角色
        r.setBuiltin(0);
        r.setStatus(1);
        roles.insert(r);
        return r;
    }

    @Transactional
    public void update(Long id, String name, String nameEn, String remark, Integer status) {
        Role r = editable(id);
        r.setName(name.trim());
        r.setNameEn(nameEn);
        r.setRemark(remark);
        if (status != null) r.setStatus(status);
        roles.updateById(r);
        refreshSessions(id);
    }

    /** 设置角色权限：只允许授予与角色类型匹配的权限。 */
    @Transactional
    public void setPermissions(Long id, List<String> codes) {
        Role r = editable(id);
        Set<String> allowed = permissions.all().stream()
                .filter(p -> r.getRoleKind().equals(p.getGrantKind()))
                .map(Permission::getCode).collect(Collectors.toSet());
        for (String c : codes) if (!allowed.contains(c)) throw new BizException("role.permissionNotAllowed", c);
        grants.deleteRolePerms(id);
        codes.stream().distinct().forEach(c -> grants.insertRolePerm(id, c));
        refreshSessions(id);
    }

    private Role editable(Long id) {
        Role r = get(id);
        if (!Role.BUSINESS.equals(r.getRoleKind())) throw new BizException("role.adminRoleReadonly");
        return r;
    }

    /** 权限变化后，持有该角色的账号需重新登录以加载新权限。 */
    private void refreshSessions(Long roleId) {
        grants.selectUserIdsByRole(roleId).forEach(sessions::removeAllForUser);
    }
}
