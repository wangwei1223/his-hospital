package com.his.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.security.CurrentUser;
import com.his.security.PasswordPolicy;
import com.his.security.SessionStore;
import com.his.system.entity.User;
import com.his.system.mapper.UserMapper;
import com.his.system.mapper.UserQueryMapper;
import com.his.system.mapper.UserQueryMapper.UserRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 账号管理（系统管理员）。授予角色由安全管理员在 GrantService 中完成。 */
@Service
public class UserService {
    private final UserMapper users;
    private final UserQueryMapper query;
    private final AuthService auth;
    private final PasswordPolicy policy;
    private final SessionStore sessions;

    public UserService(UserMapper users, UserQueryMapper query, AuthService auth, PasswordPolicy policy, SessionStore sessions) {
        this.users = users; this.query = query; this.auth = auth; this.policy = policy; this.sessions = sessions;
    }

    public PageResult<UserRow> page(PageQuery q, String keyword, String status) {
        return PageResult.of(query.page(q.toPage(), keyword, status));
    }

    public User get(Long id) {
        User u = users.selectById(id);
        if (u == null) throw BizException.notFound("user");
        return u;
    }

    /** 按账号 ID 批量取显示名（其他模块展示操作人用）。 */
    public java.util.Map<Long, String> displayNames(java.util.Collection<Long> ids) {
        java.util.List<Long> list = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (list.isEmpty()) return java.util.Map.of();
        return users.selectList(new LambdaQueryWrapper<User>().in(User::getId, list)).stream()
                .collect(java.util.stream.Collectors.toMap(User::getId, User::getDisplayName, (a, b) -> a));
    }

    /** 人员对应的账号 ID（启用的优先；没有账号返回 null）。其他模块找责任人用。 */
    public Long idByStaffId(Long staffId) {
        if (staffId == null) return null;
        return users.selectList(new LambdaQueryWrapper<User>().eq(User::getStaffId, staffId)).stream()
                .sorted(java.util.Comparator.comparing((User u) -> User.ACTIVE.equals(u.getStatus()) ? 0 : 1))
                .map(User::getId).findFirst().orElse(null);
    }

    @Transactional
    public User create(String username, String displayName, Long staffId, String initialPassword) {
        String name = username.trim();
        if (!name.matches("[A-Za-z0-9_.-]{3,50}")) throw new BizException("user.invalidUsername");
        if (users.exists(new LambdaQueryWrapper<User>().eq(User::getUsername, name)))
            throw new BizException("user.usernameTaken", name);
        policy.check(name, initialPassword);
        User u = new User();
        u.setUsername(name);
        u.setDisplayName(displayName.trim());
        u.setStaffId(staffId);
        u.setStatus(User.ACTIVE);
        u.setFailCount(0);
        u.setLocale("zh-CN");
        u.setPasswordHash("");
        u.setMustChangePwd(1);
        users.insert(u);
        auth.applyNewPassword(get(u.getId()), initialPassword, true);
        return u;
    }

    @Transactional
    public void update(Long id, String displayName, Long staffId) {
        User u = get(id);
        u.setDisplayName(displayName.trim());
        u.setStaffId(staffId);
        users.updateById(u);
    }

    @Transactional
    public void setEnabled(Long id, boolean enabled) {
        User u = get(id);
        if (u.getId().equals(CurrentUser.idOrNull())) throw new BizException("user.cannotDisableSelf");
        u.setStatus(enabled ? User.ACTIVE : User.DISABLED);
        if (enabled) { u.setFailCount(0); u.setLockedUntil(null); }
        users.updateById(u);
        if (!enabled) sessions.removeAllForUser(id);
    }

    @Transactional
    public void resetPassword(Long id, String newPassword) {
        User u = get(id);
        policy.check(u.getUsername(), newPassword);
        auth.applyNewPassword(u, newPassword, true);
        sessions.removeAllForUser(id);
    }
}
