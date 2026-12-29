package com.his.emg;

import com.his.common.api.ApiResult;
import com.his.common.i18n.Messages;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;

/**
 * 应急模式（EMG-02）：应急服务器只开放登录、应急业务和少量只读接口，其余接口返回 503，避免在过期数据上做正式业务；
 * 主系统上应急业务接口（/api/emg/local）不可用。
 */
@Component
@Order(-99)   // Spring Security（-100）之后：未登录先得 401；LocaleFilter 已设好提示语言
public class EmgModeFilter extends OncePerRequestFilter {
    static final List<String> EMERGENCY_OPEN = List.of("/api/auth/", "/api/public/", "/api/emg/local/", "/api/dicts/", "/api/org/institution");

    private final EmgProps props;
    private final JsonMapper json;
    private final Messages msg;

    public EmgModeFilter(EmgProps props, JsonMapper json, Messages msg) { this.props = props; this.json = json; this.msg = msg; }

    static boolean allowed(boolean emergency, String path) {
        if (!path.startsWith("/api/")) return true;
        if (emergency) return EMERGENCY_OPEN.stream().anyMatch(path::startsWith);
        return !path.startsWith("/api/emg/local/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String path = req.getRequestURI().substring(req.getContextPath().length());
        if (allowed(props.emergency(), path)) { chain.doFilter(req, res); return; }
        int status = props.emergency() ? 503 : 404;
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        res.getWriter().write(json.writeValueAsString(ApiResult.fail(status, msg.get(props.emergency() ? "emg.emergencyOnly" : "emg.notEmergency"))));
    }
}
