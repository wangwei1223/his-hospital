package com.his.agent;

import com.his.agent.http.Security;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SecurityTest {
    private static final List<String> ALLOWED = List.of("http://his.local", "http://localhost:5173");

    private static String check(String method, String host, String origin, String ct) {
        Security.Verdict v = Security.check(method, host, origin, ct, 18620, ALLOWED);
        return v.ok() ? "OK" : v.code();
    }

    @Test
    void hostMustBeLoopbackWithPort() {
        assertEquals("OK", check("GET", "127.0.0.1:18620", null, null));
        assertEquals("OK", check("GET", "localhost:18620", null, null));
        assertEquals("OK", check("GET", "[::1]:18620", null, null));
        // DNS 重绑定：恶意域名解析到 127.0.0.1，Host 头是该域名
        assertEquals("BAD_HOST", check("GET", "evil.example:18620", null, null));
        assertEquals("BAD_HOST", check("GET", "127.0.0.1:80", null, null));
        assertEquals("BAD_HOST", check("GET", null, null, null));
    }

    @Test
    void originMustBeAllowed() {
        assertEquals("OK", check("POST", "127.0.0.1:18620", "http://his.local", "application/json"));
        assertEquals("OK", check("POST", "127.0.0.1:18620", "HTTP://HIS.LOCAL", "application/json; charset=utf-8"));
        assertEquals("ORIGIN_NOT_ALLOWED", check("POST", "127.0.0.1:18620", "http://evil.example", "application/json"));
        assertEquals("ORIGIN_NOT_ALLOWED", check("GET", "127.0.0.1:18620", "null", null));
        assertEquals("ORIGIN_NOT_ALLOWED", check("OPTIONS", "127.0.0.1:18620", "https://his.local", null));
    }

    @Test
    void writesRequireJson() {
        assertEquals("JSON_REQUIRED", check("POST", "127.0.0.1:18620", "http://his.local", "text/plain"));
        assertEquals("JSON_REQUIRED", check("PUT", "127.0.0.1:18620", null, "application/x-www-form-urlencoded"));
        assertEquals("JSON_REQUIRED", check("POST", "127.0.0.1:18620", null, null));
        assertEquals("OK", check("GET", "127.0.0.1:18620", "http://his.local", null));
    }

    @Test
    void originsAreNormalized() {
        assertEquals("http://his.local", AgentConfig.normalizeOrigin(" HTTP://His.Local/ "));
    }
}
