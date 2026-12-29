package com.his.agent.http;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 本地服务的访问控制（纯函数，便于测试）。
 * <ul>
 *   <li>Host 必须是 127.0.0.1 / localhost / [::1] 加本端口：防 DNS 重绑定（恶意域名解析到 127.0.0.1）</li>
 *   <li>带 Origin 的请求必须来自配置的 HIS 地址：防止其他网站在后台调用读卡、打印</li>
 *   <li>POST/PUT 必须是 application/json：浏览器跨域发 JSON 一定先预检，表单类"简单请求"无法绕过</li>
 * </ul>
 * 没有 Origin 的请求（本机工具、curl）放行：本机程序本来就能直接访问设备，不在防护范围内。
 */
public final class Security {
    private Security() {}

    public record Verdict(int status, String code, String message) {
        static final Verdict OK = new Verdict(0, null, null);
        public boolean ok() { return status == 0; }
    }

    private static final Set<String> HOSTS = Set.of("127.0.0.1", "localhost", "[::1]");

    public static Verdict check(String method, String host, String origin, String contentType, int port, List<String> allowedOrigins) {
        if (host == null || !HOSTS.stream().anyMatch(h -> host.equalsIgnoreCase(h + ":" + port)))
            return new Verdict(403, "BAD_HOST", "Host not allowed");
        if (origin != null && !originAllowed(origin, allowedOrigins))
            return new Verdict(403, "ORIGIN_NOT_ALLOWED", "Origin not allowed: " + origin);
        if (("POST".equals(method) || "PUT".equals(method))
                && (contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith("application/json")))
            return new Verdict(415, "JSON_REQUIRED", "Content-Type must be application/json");
        return Verdict.OK;
    }

    public static boolean originAllowed(String origin, List<String> allowed) {
        String o = origin.trim().toLowerCase(Locale.ROOT);
        return !"null".equals(o) && allowed.contains(o);
    }
}
