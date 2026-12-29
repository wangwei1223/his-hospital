package com.his.system.service;

import com.his.common.exception.BizException;
import com.his.security.CurrentUser;
import com.his.security.SessionStore;
import com.his.system.entity.Role;
import com.his.system.entity.User;
import com.his.system.mapper.GrantMapper;
import com.his.system.mapper.RoleMapper;
import com.his.system.mapper.UserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 授权管理（安全管理员）。三员分立规则：
 * <ol>
 *   <li>一个账号最多持有一种管理员角色</li>
 *   <li>管理员角色不能与业务角色同时授予</li>
 *   <li>不能给自己授权</li>
 * </ol>
 */
@Service
public class GrantService {
    private final GrantMapper grants;
    private final RoleMapper roles;
    private final UserMapper users;
    private final SessionStore sessions;

    public GrantService(GrantMapper grants, RoleMapper roles, UserMapper users, SessionStore sessions) {
        this.grants = grants; this.roles = roles; this.users = users; this.sessions = sessions;
    }

    public record UserGrant(Long userId, List<Long> roleIds, List<Long> scopeDeptIds) {}

    public UserGrant get(Long userId) {
        user(userId);
        return new UserGrant(userId, grants.selectUserRoleIds(userId), grants.selectUserScopes(userId));
    }

    @Transactional
    public void setRoles(Long userId, List<Long> roleIds) {
        user(userId);
        if (Objects.equals(userId, CurrentUser.idOrNull())) throw new BizException("grant.cannotGrantSelf");
        List<Role> rs = roleIds.stream().distinct().map(id -> {
            Role r = roles.selectById(id);
            if (r == null) throw BizException.notFound("role");
            return r;
        }).toList();
        long adminKinds = rs.stream().map(Role::getRoleKind).filter(k -> !Role.BUSINESS.equals(k)).distinct().count();
        boolean hasBusiness = rs.stream().anyMatch(r -> Role.BUSINESS.equals(r.getRoleKind()));
        if (adminKinds > 1) throw new BizException("grant.multipleAdminKinds");
        if (adminKinds == 1 && hasBusiness) throw new BizException("grant.adminWithBusiness");
        grants.deleteUserRoles(userId);
        rs.forEach(r -> grants.insertUserRole(userId, r.getId()));
        sessions.removeAllForUser(userId);
    }

    @Transactional
    public void setScopes(Long userId, List<Long> deptIds) {
        user(userId);
        if (Objects.equals(userId, CurrentUser.idOrNull())) throw new BizException("grant.cannotGrantSelf");
        grants.deleteUserScopes(userId);
        deptIds.stream().distinct().forEach(d -> grants.insertUserScope(userId, d));
        sessions.removeAllForUser(userId);
    }

    @Transactional
    public void unlock(Long userId) {
        User u = user(userId);
        u.setFailCount(0);
        u.setLockedUntil(null);
        if (User.LOCKED.equals(u.getStatus())) u.setStatus(User.ACTIVE);
        users.updateById(u);
    }

    private User user(Long id) {
        User u = users.selectById(id);
        if (u == null) throw BizException.notFound("user");
        return u;
    }
}
