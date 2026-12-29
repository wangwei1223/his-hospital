package com.his.agent;

import java.nio.file.Path;
import java.util.Locale;

/** 本机目录：Windows %APPDATA%\HISAgent，macOS ~/Library/Application Support/HISAgent，其他 ~/.his-agent。可用 -Dhis.agent.home 覆盖。 */
public final class AgentPaths {
    private AgentPaths() {}

    public static Path home() {
        String override = System.getProperty("his.agent.home");
        if (override != null && !override.isBlank()) return Path.of(override);
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String user = System.getProperty("user.home");
        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            return Path.of(appData != null ? appData : user, "HISAgent");
        }
        if (os.contains("mac")) return Path.of(user, "Library", "Application Support", "HISAgent");
        return Path.of(user, ".his-agent");
    }

    public static Path config() { return home().resolve("config.json"); }
    public static Path prints() { return home().resolve("prints"); }
    public static Path logs() { return home().resolve("logs"); }
}
