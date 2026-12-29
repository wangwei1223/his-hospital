package com.his.common.config;

import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.ConfigurableEnvironment;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

/**
 * 启动保护：防止带着仓库中公开的开发配置（开发密钥、演示数据、演示口令）连上正式数据库。
 * <p>
 * 在配置加载完成、连接数据库和执行 Flyway 之前检查（注册在 META-INF/spring.factories），不通过则拒绝启动：
 * <ul>
 *   <li>启用了 prod 配置却使用开发值 —— 一律拒绝；</li>
 *   <li>使用开发值且数据库不在本机 —— 拒绝，除非显式设置 HIS_ALLOW_DEV_CONFIG=true（如独立的演示服务器）。</li>
 * </ul>
 */
public class StartupGuard implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {

    /** application-dev.yml 中公开的开发值。 */
    static final String DEV_SM4_KEY = "0123456789abcdeffedcba9876543210";
    static final String DEV_HMAC_KEY = "dev-only-hmac-key-change-me";
    static final String DEV_EMG_KEY = "dev-only-emg-sync-key";
    static final String DEV_ADMIN_PASSWORD = "Admin@123456";

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        ConfigurableEnvironment env = event.getEnvironment();
        boolean prod = List.of(env.getActiveProfiles()).contains("prod");
        String problem = check(prod, env::getProperty);
        if (problem != null) throw new IllegalStateException(problem);
    }

    /** 返回拒绝启动的原因；可以启动时返回 null。 */
    static String check(boolean prodProfile, Function<String, String> prop) {
        List<String> dev = devValuesInUse(prop);
        if (dev.isEmpty()) return null;
        String items = String.join(", ", dev);
        if (prodProfile)
            return "启动保护：prod 配置下不能使用仓库中公开的开发值（" + items + "）。请通过环境变量提供生产密钥和口令，见 docs/deployment.md。"
                    + " / Startup guard: the prod profile must not use the public development values (" + items + ").";
        if (Boolean.parseBoolean(prop.apply("his.allow-dev-config"))) return null;
        String url = prop.apply("spring.datasource.url");
        if (isLocalDatabase(url)) return null;
        return "启动保护：当前使用开发配置（" + items + "），但数据库不在本机（" + url + "）。"
                + "生产环境请设置 SPRING_PROFILES_ACTIVE=prod 并通过环境变量提供密钥，见 docs/deployment.md；"
                + "确实要用开发配置运行独立的演示服务器时，设置 HIS_ALLOW_DEV_CONFIG=true。"
                + " / Startup guard: development configuration (" + items + ") with a non-local database. "
                + "Set SPRING_PROFILES_ACTIVE=prod and provide keys via environment variables, or set HIS_ALLOW_DEV_CONFIG=true for a standalone demo server.";
    }

    static List<String> devValuesInUse(Function<String, String> prop) {
        List<String> found = new ArrayList<>();
        String sm4 = prop.apply("his.crypto.sm4-key");
        if (sm4 != null && sm4.equalsIgnoreCase(DEV_SM4_KEY)) found.add("his.crypto.sm4-key");
        if (DEV_HMAC_KEY.equals(prop.apply("his.crypto.hmac-key"))) found.add("his.crypto.hmac-key");
        if (DEV_EMG_KEY.equals(prop.apply("his.emg.key"))) found.add("his.emg.key");
        if (DEV_ADMIN_PASSWORD.equals(prop.apply("his.init.admin-password"))) found.add("his.init.admin-password");
        if (Boolean.parseBoolean(prop.apply("his.demo.enabled"))) found.add("his.demo.enabled");
        String flyway = Objects.toString(prop.apply("spring.flyway.locations"), "");
        if (flyway.contains("db/demo")) found.add("spring.flyway.locations=db/demo");
        return found;
    }

    /** jdbc:postgresql://host:port/db 的主机是否为本机（localhost、127.x、::1）；无法解析时按非本机处理。 */
    static boolean isLocalDatabase(String jdbcUrl) {
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:")) return false;
        try {
            String host = URI.create(jdbcUrl.substring(5)).getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.ROOT).replaceAll("^\\[|]$", "");
            return host.equals("localhost") || host.startsWith("127.") || host.equals("::1") || host.equals("0:0:0:0:0:0:0:1");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
