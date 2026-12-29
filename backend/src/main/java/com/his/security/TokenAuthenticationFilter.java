package com.his.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 解析 Authorization: Bearer 令牌，建立安全上下文。 */
public class TokenAuthenticationFilter extends OncePerRequestFilter {
    public static final String BACKGROUND_HEADER = "X-HIS-Background";
    private final SessionStore store;
    public TokenAuthenticationFilter(SessionStore store) { this.store = store; }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String h = req.getHeader("Authorization");
        if (h != null && h.startsWith("Bearer ")) {
            String token = h.substring(7).trim();
            // 前端在用户一段时间无键盘/鼠标操作时给请求加 X-HIS-Background: 1（定时刷新等），这类请求不续期会话
            SessionUser u = "1".equals(req.getHeader(BACKGROUND_HEADER)) ? store.peek(token) : store.touch(token);
            if (u != null) {
                List<GrantedAuthority> auth = new ArrayList<>();
                // 首次登录或口令过期：只授予修改口令所需的最小权限
                if (u.mustChangePassword()) {
                    auth.add(new SimpleGrantedAuthority("PWD_CHANGE_ONLY"));
                } else if (u.mustEnrollMfa()) {
                    // 须启用双因素认证的管理员尚未绑定：只能访问 /api/auth/**（绑定认证器）
                    auth.add(new SimpleGrantedAuthority("MFA_ENROLL_ONLY"));
                } else {
                    u.permissions().forEach(p -> auth.add(new SimpleGrantedAuthority(p)));
                    u.roleKinds().forEach(k -> auth.add(new SimpleGrantedAuthority("ROLE_" + k)));
                    auth.add(new SimpleGrantedAuthority("ROLE_USER"));
                }
                SecurityContextHolder.getContext()
                        .setAuthentication(new UsernamePasswordAuthenticationToken(u, token, auth));
            }
        }
        chain.doFilter(req, res);
    }
}
