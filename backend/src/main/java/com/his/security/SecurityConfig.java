package com.his.security;

import com.his.common.api.ApiResult;
import com.his.common.i18n.Messages;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import tools.jackson.databind.json.JsonMapper;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, SessionStore store, JsonMapper json, Messages msg) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)   // 令牌放在请求头中，不使用 Cookie，无 CSRF 风险
            .httpBasic(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a
                .requestMatchers("/api/auth/login", "/api/auth/login/mfa", "/api/public/**", "/actuator/health").permitAll()
                .requestMatchers("/api/auth/**").authenticated()
                .requestMatchers("/api/**").hasAuthority("ROLE_USER")
                .anyRequest().denyAll())
            .exceptionHandling(e -> e
                .authenticationEntryPoint((req, res, ex) -> {
                    res.setStatus(401);
                    res.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    res.setCharacterEncoding("UTF-8");
                    res.getWriter().write(json.writeValueAsString(ApiResult.fail(401, msg.get("error.unauthorized"))));
                })
                .accessDeniedHandler((req, res, ex) -> {
                    res.setStatus(403);
                    res.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    res.setCharacterEncoding("UTF-8");
                    var cu = CurrentUser.getOrNull();
                    String key = cu != null && cu.mustChangePassword() ? "auth.mustChangePassword"
                            : cu != null && cu.mustEnrollMfa() ? "auth.mfa.enrollRequired" : "error.forbidden";
                    res.getWriter().write(json.writeValueAsString(ApiResult.fail(403, msg.get(key))));
                }))
            .addFilterBefore(new TokenAuthenticationFilter(store), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /** 不使用 Spring Security 默认的用户体系（避免生成默认口令）。 */
    @Bean
    public UserDetailsService noUserDetails() {
        return username -> { throw new UsernameNotFoundException(username); };
    }
}
