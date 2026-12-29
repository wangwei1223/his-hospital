package com.his.security;

import com.his.common.exception.BizException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** 获取当前登录用户。 */
public final class CurrentUser {
    private CurrentUser() {}

    public static SessionUser getOrNull() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return (a != null && a.getPrincipal() instanceof SessionUser u) ? u : null;
    }

    public static SessionUser get() {
        SessionUser u = getOrNull();
        if (u == null) throw new BizException(HttpStatus.UNAUTHORIZED, "error.unauthorized");
        return u;
    }

    public static Long idOrNull() {
        SessionUser u = getOrNull();
        return u == null ? null : u.userId();
    }

    public static Long orgIdOr(Long fallback) {
        SessionUser u = getOrNull();
        return u == null ? fallback : u.orgId();
    }

    public static String token() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a == null || a.getCredentials() == null ? null : a.getCredentials().toString();
    }
}
