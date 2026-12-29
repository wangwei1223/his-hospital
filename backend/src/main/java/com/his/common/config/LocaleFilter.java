package com.his.common.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.LocaleResolver;

import java.io.IOException;

/**
 * 在安全过滤器之前确定请求语言。否则“未登录”“无权限”等由安全过滤器直接返回的提示
 * 会使用服务器系统语言，而不是请求头 Accept-Language（缺省中文）。
 */
@Component
// 须在 Spring Boot 的 RequestContextFilter（-105）之后、Spring Security（-100）之前
@Order(-101)
public class LocaleFilter extends OncePerRequestFilter {
    private final LocaleResolver resolver;
    public LocaleFilter(LocaleResolver resolver) { this.resolver = resolver; }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        LocaleContextHolder.setLocale(resolver.resolveLocale(req));
        try {
            chain.doFilter(req, res);
        } finally {
            LocaleContextHolder.resetLocaleContext();
        }
    }
}
