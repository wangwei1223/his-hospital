package com.his.common.config;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StartupGuardTest {

    private static Map<String, String> devConfig(String dbUrl) {
        Map<String, String> m = new HashMap<>();
        m.put("spring.datasource.url", dbUrl);
        m.put("his.crypto.sm4-key", StartupGuard.DEV_SM4_KEY);
        m.put("his.crypto.hmac-key", StartupGuard.DEV_HMAC_KEY);
        m.put("his.demo.enabled", "true");
        m.put("spring.flyway.locations", "classpath:db/migration,classpath:db/demo");
        return m;
    }

    private static Map<String, String> prodConfig(String dbUrl) {
        Map<String, String> m = new HashMap<>();
        m.put("spring.datasource.url", dbUrl);
        m.put("his.crypto.sm4-key", "a1b2c3d4e5f60718293a4b5c6d7e8f90");
        m.put("his.crypto.hmac-key", "prod-secret-from-env");
        m.put("spring.flyway.locations", "classpath:db/migration");
        return m;
    }

    @Test
    void devConfigOnLocalDatabaseStarts() {
        assertNull(StartupGuard.check(false, devConfig("jdbc:postgresql://localhost:5432/his")::get));
        assertNull(StartupGuard.check(false, devConfig("jdbc:postgresql://127.0.0.1:5432/his_emg")::get));
        assertNull(StartupGuard.check(false, devConfig("jdbc:postgresql://[::1]:5432/his")::get));
    }

    @Test
    void devConfigOnRemoteDatabaseIsRefused() {
        String r = StartupGuard.check(false, devConfig("jdbc:postgresql://10.0.0.21:5432/his")::get);
        assertNotNull(r);
        assertTrue(r.contains("his.crypto.sm4-key") && r.contains("HIS_ALLOW_DEV_CONFIG"));
        assertNotNull(StartupGuard.check(false, devConfig("jdbc:postgresql://db1,db2/his")::get));
        assertNotNull(StartupGuard.check(false, devConfig(null)::get));
    }

    @Test
    void explicitFlagAllowsStandaloneDemoServer() {
        Map<String, String> m = devConfig("jdbc:postgresql://10.0.0.21:5432/his");
        m.put("his.allow-dev-config", "true");
        assertNull(StartupGuard.check(false, m::get));
    }

    @Test
    void prodProfileNeverAcceptsDevValues() {
        Map<String, String> m = prodConfig("jdbc:postgresql://localhost:5432/his");
        m.put("his.crypto.hmac-key", StartupGuard.DEV_HMAC_KEY);
        m.put("his.allow-dev-config", "true");
        String r = StartupGuard.check(true, m::get);
        assertNotNull(r);
        assertTrue(r.contains("his.crypto.hmac-key"));
        Map<String, String> e = prodConfig("jdbc:postgresql://10.0.0.21:5432/his");
        e.put("his.emg.key", StartupGuard.DEV_EMG_KEY);
        assertNotNull(StartupGuard.check(true, e::get));
    }

    @Test
    void realProductionConfigStarts() {
        assertNull(StartupGuard.check(true, prodConfig("jdbc:postgresql://10.0.0.21:5432/his")::get));
        assertNull(StartupGuard.check(false, prodConfig("jdbc:postgresql://10.0.0.21:5432/his")::get));
    }

    @Test
    void sm4KeyComparisonIgnoresCase() {
        Map<String, String> m = prodConfig("jdbc:postgresql://10.0.0.21:5432/his");
        m.put("his.crypto.sm4-key", StartupGuard.DEV_SM4_KEY.toUpperCase());
        assertNotNull(StartupGuard.check(true, m::get));
    }
}
