package com.his.security;

import java.time.LocalDateTime;
import java.util.Set;

/** 登录会话中保存的用户上下文（存于 Redis）。 */
public record SessionUser(
        Long userId,
        Long orgId,
        String username,
        String displayName,
        Long staffId,
        Set<String> roleCodes,
        Set<String> roleKinds,
        Set<String> permissions,
        Set<Long> scopeDeptIds,
        String locale,
        boolean mustChangePassword,
        String ip,
        LocalDateTime loginAt,
        boolean mustEnrollMfa) {

    public boolean has(String perm) { return permissions != null && permissions.contains(perm); }

    public SessionUser withPasswordChanged() {
        return new SessionUser(userId, orgId, username, displayName, staffId, roleCodes, roleKinds, permissions,
                scopeDeptIds, locale, false, ip, loginAt, mustEnrollMfa);
    }

    public SessionUser withMustEnrollMfa() {
        return new SessionUser(userId, orgId, username, displayName, staffId, roleCodes, roleKinds, permissions,
                scopeDeptIds, locale, mustChangePassword, ip, loginAt, true);
    }

    /** 已绑定双因素认证：解除"只能绑定"的限制。 */
    public SessionUser withMfaEnrolled() {
        return new SessionUser(userId, orgId, username, displayName, staffId, roleCodes, roleKinds, permissions,
                scopeDeptIds, locale, mustChangePassword, ip, loginAt, false);
    }

    public SessionUser withLocale(String newLocale) {
        return new SessionUser(userId, orgId, username, displayName, staffId, roleCodes, roleKinds, permissions,
                scopeDeptIds, newLocale, mustChangePassword, ip, loginAt, mustEnrollMfa);
    }
}
