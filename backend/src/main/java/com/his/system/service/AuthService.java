package com.his.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.audit.AuditService;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import com.his.security.*;
import com.his.system.entity.PasswordHistory;
import com.his.system.entity.Role;
import com.his.system.entity.User;
import com.his.system.mapper.GrantMapper;
import com.his.system.mapper.PasswordHistoryMapper;
import com.his.system.mapper.RoleMapper;
import com.his.system.mapper.UserMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
public class AuthService {
    private static final String MODULE = "AUTH";
    private final UserMapper users;
    private final RoleMapper roles;
    private final GrantMapper grants;
    private final PasswordHistoryMapper history;
    private final PermissionService permissions;
    private final ParamService params;
    private final SmCrypto crypto;
    private final SessionStore sessions;
    private final PasswordPolicy policy;
    private final AuditService audit;
    private final StringRedisTemplate redis;

    /** 不存在的账号也计失败次数并"锁定"，提示与真实账号一致，避免通过登录提示判断账号是否存在（等保：防账号枚举）。 */
    private static final String UNKNOWN_FAIL = "his:login:fail:", UNKNOWN_LOCK = "his:login:lock:";

    public AuthService(UserMapper users, RoleMapper roles, GrantMapper grants, PasswordHistoryMapper history,
                       PermissionService permissions, ParamService params, SmCrypto crypto, SessionStore sessions,
                       PasswordPolicy policy, AuditService audit, StringRedisTemplate redis) {
        this.users = users; this.roles = roles; this.grants = grants; this.history = history;
        this.permissions = permissions; this.params = params; this.crypto = crypto;
        this.sessions = sessions; this.policy = policy; this.audit = audit; this.redis = redis;
    }

    /**
     * 登录结果。口令通过但须验证动态码时 token 为空、mfaRequired=true，凭 mfaTicket 调 /api/auth/login/mfa 完成登录；
     * mustEnrollMfa=true 表示须先绑定认证器（会话只能访问绑定页面）。
     */
    public record LoginResult(String token, boolean mustChangePassword, boolean mfaRequired, String mfaTicket, boolean mustEnrollMfa) {}

    private MfaService mfa;

    @org.springframework.beans.factory.annotation.Autowired
    void setMfa(MfaService mfa) { this.mfa = mfa; }

    // 不加 @Transactional：失败计数必须在抛出异常前落库
    public LoginResult login(String username, String password) {
        User u = users.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, username == null ? "" : username.trim()));
        if (u == null) {
            audit.record(null, username, null, "LOGIN", MODULE, "USER", null, "unknown user", false, "bad credentials");
            throw unknownUserFailure(username);
        }
        LocalDateTime now = LocalDateTime.now();
        if (u.getLockedUntil() != null && u.getLockedUntil().isAfter(now)) {
            fail(u, "locked");
            long minutes = Math.max(1, Duration.between(now, u.getLockedUntil()).toMinutes() + 1);
            throw new BizException(HttpStatus.UNAUTHORIZED, "auth.locked", minutes);
        }
        if (!crypto.verifyPassword(password, u.getPasswordHash())) {
            int max = params.getInt("security.login.maxFailCount", 5);
            int count = (u.getFailCount() == null ? 0 : u.getFailCount()) + 1;
            u.setFailCount(count);
            if (count >= max) {
                int lock = params.getInt("security.login.lockMinutes", 30);
                u.setStatus(User.LOCKED);
                u.setLockedUntil(now.plusMinutes(lock));
                users.updateById(u);
                fail(u, "bad password, locked");
                throw new BizException(HttpStatus.UNAUTHORIZED, "auth.lockedNow", max, lock);
            }
            users.updateById(u);
            fail(u, "bad password");
            throw new BizException(HttpStatus.UNAUTHORIZED, "auth.badCredentialsRemaining", max - count);
        }
        // 停用状态在口令正确后才提示，口令错误时与普通账号一样计数
        if (User.DISABLED.equals(u.getStatus())) {
            fail(u, "disabled");
            throw new BizException(HttpStatus.UNAUTHORIZED, "auth.disabled");
        }

        boolean expired = u.getPwdChangedAt() == null
                || u.getPwdChangedAt().plusDays(params.getInt("security.password.expireDays", 90)).isBefore(now);
        boolean mustChange = Integer.valueOf(1).equals(u.getMustChangePwd()) || expired;

        // 已启用双因素：口令正确后还要验证动态码。失败次数此时不清零，动态码错误继续累计，防止"口令登录清零 + 猜动态码"
        if (mfa.enabled(u.getId())) {
            audit.record(u.getId(), u.getUsername(), u.getOrgId(), "LOGIN_PASSWORD", MODULE, "USER", String.valueOf(u.getId()),
                    "password ok, second factor pending", true, null);
            return new LoginResult(null, mustChange, true, mfa.issueTicket(u.getId(), mustChange), false);
        }
        return finishLogin(u, mustChange, null);
    }

    /** 登录第二步：动态码或恢复码。错误计入登录失败次数（同样会锁定）。 */
    public LoginResult loginMfa(String ticket, String code) {
        MfaService.Ticket t = mfa.ticket(ticket);
        if (t == null) throw new BizException(HttpStatus.UNAUTHORIZED, "auth.mfa.ticketExpired");
        User u = users.selectById(t.userId());
        if (u == null) { mfa.dropTicket(ticket); throw new BizException(HttpStatus.UNAUTHORIZED, "auth.mfa.ticketExpired"); }
        LocalDateTime now = LocalDateTime.now();
        if (u.getLockedUntil() != null && u.getLockedUntil().isAfter(now)) {
            mfa.dropTicket(ticket);
            fail(u, "locked");
            throw new BizException(HttpStatus.UNAUTHORIZED, "auth.locked", Math.max(1, Duration.between(now, u.getLockedUntil()).toMinutes() + 1));
        }
        MfaService.Check c = mfa.verify(u.getId(), code);
        if (c == MfaService.Check.BAD) {
            int max = params.getInt("security.login.maxFailCount", 5);
            int count = (u.getFailCount() == null ? 0 : u.getFailCount()) + 1;
            u.setFailCount(count);
            if (count >= max) {
                int lock = params.getInt("security.login.lockMinutes", 30);
                u.setStatus(User.LOCKED);
                u.setLockedUntil(now.plusMinutes(lock));
                users.updateById(u);
                mfa.dropTicket(ticket);
                fail(u, "bad second factor, locked");
                throw new BizException(HttpStatus.UNAUTHORIZED, "auth.lockedNow", max, lock);
            }
            users.updateById(u);
            fail(u, "bad second factor");
            // 400：票据仍有效，可再输；401（超时、锁定）时前端回到第一步
            throw new BizException("auth.mfa.badCodeRemaining", max - count);
        }
        mfa.dropTicket(ticket);
        return finishLogin(u, t.mustChangePassword(), c == MfaService.Check.RECOVERY ? "mfa recovery code" : "mfa totp");
    }

    private LoginResult finishLogin(User u, boolean mustChange, String factor) {
        LocalDateTime now = LocalDateTime.now();
        u.setFailCount(0);
        u.setLockedUntil(null);
        u.setStatus(User.ACTIVE);
        u.setLastLoginAt(now);
        u.setLastLoginIp(ClientInfo.ip());
        users.updateById(u);

        SessionUser su = buildSession(u, mustChange);
        boolean enroll = factor == null && mfa.required(su.roleKinds());
        if (enroll) su = su.withMustEnrollMfa();
        String token = sessions.create(su);
        String detail = String.join("; ", java.util.stream.Stream.of(mustChange ? "must change password" : null, factor,
                enroll ? "must enroll mfa" : null).filter(java.util.Objects::nonNull).toList());
        audit.record(u.getId(), u.getUsername(), u.getOrgId(), "LOGIN", MODULE, "USER", String.valueOf(u.getId()),
                detail.isEmpty() ? null : detail, true, null);
        return new LoginResult(token, mustChange, false, null, enroll);
    }

    /** 当场授权的授权人。 */
    public record Authorizer(Long userId, String displayName) {}

    /**
     * 当场授权（如超限折扣）：授权人在操作员电脑上输入自己的账号口令。口令错误计入登录失败次数（同样会锁定），
     * 授权人必须有 permCode 权限且不能是当前操作员本人。成功与失败都记审计。
     */
    public Authorizer authorize(String username, String password, String permCode) {
        SessionUser op = CurrentUser.get();
        User u = users.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, username == null ? "" : username.trim()));
        if (u == null) {
            audit.record("AUTHORIZE", MODULE, "USER", null, permCode, false, "unknown user");
            throw new BizException("auth.authorizeFailed");
        }
        LocalDateTime now = LocalDateTime.now();
        if (!User.ACTIVE.equals(u.getStatus()) && !(User.LOCKED.equals(u.getStatus()) && u.getLockedUntil() != null && u.getLockedUntil().isBefore(now))) {
            audit.record("AUTHORIZE", MODULE, "USER", String.valueOf(u.getId()), permCode, false, "user not active");
            throw new BizException("auth.authorizeFailed");
        }
        if (u.getLockedUntil() != null && u.getLockedUntil().isAfter(now)) {
            audit.record("AUTHORIZE", MODULE, "USER", String.valueOf(u.getId()), permCode, false, "locked");
            throw new BizException("auth.authorizeFailed");
        }
        if (!crypto.verifyPassword(password, u.getPasswordHash())) {
            int max = params.getInt("security.login.maxFailCount", 5);
            int count = (u.getFailCount() == null ? 0 : u.getFailCount()) + 1;
            u.setFailCount(count);
            if (count >= max) {
                u.setStatus(User.LOCKED);
                u.setLockedUntil(now.plusMinutes(params.getInt("security.login.lockMinutes", 30)));
            }
            users.updateById(u);
            audit.record("AUTHORIZE", MODULE, "USER", String.valueOf(u.getId()), permCode, false, "bad password");
            throw new BizException("auth.authorizeFailed");
        }
        if (u.getId().equals(op.userId())) {
            audit.record("AUTHORIZE", MODULE, "USER", String.valueOf(u.getId()), permCode, false, "self");
            throw new BizException("auth.authorizeSelf");
        }
        if (!permissions.codesOfUser(u.getId()).contains(permCode)) {
            audit.record("AUTHORIZE", MODULE, "USER", String.valueOf(u.getId()), permCode, false, "no permission");
            throw new BizException("auth.authorizeNoPermission");
        }
        if (u.getFailCount() != null && u.getFailCount() > 0) { u.setFailCount(0); users.updateById(u); }
        audit.record("AUTHORIZE", MODULE, "USER", String.valueOf(u.getId()), permCode, true, null);
        return new Authorizer(u.getId(), u.getDisplayName());
    }

    public SessionUser buildSession(User u, boolean mustChange) {
        List<Role> rs = roles.selectByUser(u.getId());
        return new SessionUser(u.getId(), u.getOrgId(), u.getUsername(), u.getDisplayName(), u.getStaffId(),
                rs.stream().map(Role::getCode).collect(Collectors.toSet()),
                rs.stream().map(Role::getRoleKind).collect(Collectors.toSet()),
                new HashSet<>(permissions.codesOfUser(u.getId())),
                new HashSet<>(grants.selectUserScopes(u.getId())),
                u.getLocale(), mustChange, ClientInfo.ip(), LocalDateTime.now(), false);
    }

    /** 不存在的账号：按用户名在 Redis 计失败次数，达到上限后"锁定"同样时长；计数 1 天后自动清除。 */
    private BizException unknownUserFailure(String username) {
        String name = username == null ? "" : username.trim();
        if (name.length() > 64) name = name.substring(0, 64);
        Long ttl = redis.getExpire(UNKNOWN_LOCK + name, TimeUnit.SECONDS);
        if (ttl != null && ttl > 0) return new BizException(HttpStatus.UNAUTHORIZED, "auth.locked", Math.max(1, ttl / 60 + 1));
        int max = params.getInt("security.login.maxFailCount", 5);
        Long n = redis.opsForValue().increment(UNKNOWN_FAIL + name);
        long count = n == null ? 1 : n;
        if (count == 1) redis.expire(UNKNOWN_FAIL + name, Duration.ofDays(1));
        if (count >= max) {
            int lock = params.getInt("security.login.lockMinutes", 30);
            redis.opsForValue().set(UNKNOWN_LOCK + name, "1", Duration.ofMinutes(lock));
            return new BizException(HttpStatus.UNAUTHORIZED, "auth.lockedNow", max, lock);
        }
        return new BizException(HttpStatus.UNAUTHORIZED, "auth.badCredentialsRemaining", max - count);
    }

    private void fail(User u, String reason) {
        audit.record(u.getId(), u.getUsername(), u.getOrgId(), "LOGIN", MODULE, "USER", String.valueOf(u.getId()),
                reason, false, reason);
    }

    public void logout() {
        SessionUser u = CurrentUser.getOrNull();
        String token = CurrentUser.token();
        if (token != null) sessions.remove(token, u == null ? null : u.userId());
        if (u != null) audit.record("LOGOUT", MODULE, "USER", String.valueOf(u.userId()), null, true, null);
    }

    @Transactional
    public void changePassword(String oldPassword, String newPassword) {
        SessionUser su = CurrentUser.get();
        User u = users.selectById(su.userId());
        if (!crypto.verifyPassword(oldPassword, u.getPasswordHash())) {
            audit.record("CHANGE_PASSWORD", MODULE, "USER", String.valueOf(u.getId()), null, false, "bad old password");
            throw new BizException("auth.oldPasswordWrong");
        }
        policy.check(u.getUsername(), newPassword);
        ensureNotReused(u, newPassword);
        applyNewPassword(u, newPassword, false);
        sessions.save(CurrentUser.token(), su.withPasswordChanged());
        audit.record("CHANGE_PASSWORD", MODULE, "USER", String.valueOf(u.getId()), null, true, null);
    }

    /** 检查新口令不与当前口令及最近 N 次历史口令相同。 */
    private void ensureNotReused(User u, String newPassword) {
        int n = params.getInt("security.password.historyCount", 3);
        if (crypto.verifyPassword(newPassword, u.getPasswordHash())) throw new BizException("auth.password.reused", n);
        List<PasswordHistory> recent = history.selectList(new LambdaQueryWrapper<PasswordHistory>()
                .eq(PasswordHistory::getUserId, u.getId()).orderByDesc(PasswordHistory::getCreatedAt).last("LIMIT " + n));
        for (PasswordHistory h : recent)
            if (crypto.verifyPassword(newPassword, h.getPasswordHash())) throw new BizException("auth.password.reused", n);
    }

    /** 设置新口令并记录历史。mustChange=true 用于管理员重置（下次登录须修改）。 */
    public void applyNewPassword(User u, String newPassword, boolean mustChange) {
        if (u.getPasswordHash() != null) {
            PasswordHistory h = new PasswordHistory();
            h.setUserId(u.getId());
            h.setPasswordHash(u.getPasswordHash());
            h.setCreatedAt(LocalDateTime.now());
            history.insert(h);
        }
        u.setPasswordHash(crypto.hashPassword(newPassword));
        u.setPwdChangedAt(LocalDateTime.now());
        u.setMustChangePwd(mustChange ? 1 : 0);
        users.updateById(u);
    }

    public void changeLocale(String locale) {
        if (!"zh-CN".equals(locale) && !"en-US".equals(locale)) throw new BizException("error.validation", "locale");
        SessionUser su = CurrentUser.get();
        User u = users.selectById(su.userId());
        u.setLocale(locale);
        users.updateById(u);
        sessions.save(CurrentUser.token(), su.withLocale(locale));
    }
}
