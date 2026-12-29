package com.his.security;

import com.his.system.service.ParamService;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;

/**
 * 服务端会话：令牌为随机串，会话内容存 Redis，按“会话超时”参数滑动过期。
 * 修改权限、停用账号时调用 {@link #removeAllForUser} 强制重新登录。
 */
@Component
public class SessionStore {
    private static final String KEY = "his:session:";
    private static final String USER_KEY = "his:user-sessions:";
    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final ParamService params;
    private final SecureRandom random = new SecureRandom();

    public SessionStore(StringRedisTemplate redis, JsonMapper json, ParamService params) {
        this.redis = redis;
        this.json = json;
        this.params = params;
    }

    private Duration ttl() { return Duration.ofMinutes(params.getInt("security.session.timeoutMinutes", 30)); }

    public String create(SessionUser user) {
        if (params.getBool("security.session.singleLogin", false)) removeAllForUser(user.userId());
        byte[] b = new byte[32];
        random.nextBytes(b);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        save(token, user);
        redis.opsForSet().add(USER_KEY + user.userId(), token);
        return token;
    }

    public void save(String token, SessionUser user) {
        redis.opsForValue().set(KEY + token, json.writeValueAsString(user), ttl());
    }

    /** 读取并续期。 */
    public SessionUser touch(String token) {
        return read(token, true);
    }

    /** 只读取不续期：页面自动刷新等后台请求不算用户操作，不能让无人值守的页面一直保持登录。 */
    public SessionUser peek(String token) {
        return read(token, false);
    }

    private SessionUser read(String token, boolean renew) {
        String v = redis.opsForValue().get(KEY + token);
        if (v == null) return null;
        try {
            SessionUser u = json.readValue(v, SessionUser.class);
            if (renew) redis.expire(KEY + token, ttl());
            return u;
        } catch (tools.jackson.core.JacksonException e) {
            // 会话结构升级后旧版本会话读不出（如新增双因素字段）：作废，前端收到 401 回登录页重新登录
            redis.delete(KEY + token);
            return null;
        }
    }

    public void remove(String token, Long userId) {
        redis.delete(KEY + token);
        if (userId != null) redis.opsForSet().remove(USER_KEY + userId, token);
    }

    public void removeAllForUser(Long userId) {
        Set<String> tokens = redis.opsForSet().members(USER_KEY + userId);
        if (tokens != null) tokens.forEach(t -> redis.delete(KEY + t));
        redis.delete(USER_KEY + userId);
    }
}
