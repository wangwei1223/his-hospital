package com.his.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** 当前请求的客户端 IP 与 User-Agent（经 Nginx 反向代理时取 X-Forwarded-For 第一个地址）。 */
public final class ClientInfo {
    private ClientInfo() {}

    public static HttpServletRequest request() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a ? a.getRequest() : null;
    }

    public static String ip() {
        HttpServletRequest r = request();
        if (r == null) return null;
        String f = r.getHeader("X-Forwarded-For");
        if (f != null && !f.isBlank()) return f.split(",")[0].trim();
        return r.getRemoteAddr();
    }

    public static String userAgent() {
        HttpServletRequest r = request();
        if (r == null) return null;
        String ua = r.getHeader("User-Agent");
        return ua != null && ua.length() > 300 ? ua.substring(0, 300) : ua;
    }
}
