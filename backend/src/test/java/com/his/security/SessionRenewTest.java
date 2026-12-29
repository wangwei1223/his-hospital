package com.his.security;

import com.his.system.service.ParamService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 会话续期：后台请求（X-HIS-Background: 1）只校验不续期，用户操作的请求照常续期。 */
class SessionRenewTest {

    @AfterEach
    void clear() { SecurityContextHolder.clearContext(); }

    @SuppressWarnings("unchecked")
    private static StringRedisTemplate redisWithSession() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get("his:session:tok")).thenReturn("{}");
        return redis;
    }

    @Test
    void peekDoesNotRenewButTouchDoes() {
        StringRedisTemplate redis = redisWithSession();
        JsonMapper json = mock(JsonMapper.class);
        ParamService params = mock(ParamService.class);
        when(params.getInt(eq("security.session.timeoutMinutes"), anyInt())).thenReturn(30);
        SessionStore store = new SessionStore(redis, json, params);

        store.peek("tok");
        verify(redis, never()).expire(anyString(), any(Duration.class));
        store.touch("tok");
        verify(redis).expire("his:session:tok", Duration.ofMinutes(30));
    }

    @Test
    void filterUsesPeekForBackgroundRequests() throws Exception {
        SessionStore store = mock(SessionStore.class);
        TokenAuthenticationFilter f = new TokenAuthenticationFilter(store);
        FilterChain chain = mock(FilterChain.class);

        MockHttpServletRequest bg = new MockHttpServletRequest("GET", "/api/clinic/board");
        bg.addHeader("Authorization", "Bearer tok");
        bg.addHeader(TokenAuthenticationFilter.BACKGROUND_HEADER, "1");
        f.doFilter(bg, new MockHttpServletResponse(), chain);
        verify(store).peek("tok");
        verify(store, never()).touch(anyString());

        MockHttpServletRequest user = new MockHttpServletRequest("GET", "/api/clinic/board");
        user.addHeader("Authorization", "Bearer tok");
        f.doFilter(user, new MockHttpServletResponse(), chain);
        verify(store).touch("tok");
    }
}
