package com.his.emg;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 离线应急配置（EMG）。生产环境通过环境变量提供，同步密钥不得写入代码仓库。
 * @param mode        MAIN 主系统（默认）/ EMERGENCY 应急服务器
 * @param code        应急服务器编码（1-8 位大写字母或数字），出现在应急单据号中，多台应急服务器须不同
 * @param mainUrl     应急服务器访问主系统的地址，如 http://10.0.0.10:8080
 * @param key         主系统与应急服务器共用的同步密钥（至少 16 位）；为空时同步、上传接口关闭
 * @param syncMinutes 应急服务器自动同步间隔（分钟），0 表示只手动同步
 * @param scheduleDays 同步号源的天数（含当天）
 */
@ConfigurationProperties(prefix = "his.emg")
public record EmgProps(String mode, String code, String mainUrl, String key, Integer syncMinutes, Integer scheduleDays) {
    public boolean emergency() { return "EMERGENCY".equalsIgnoreCase(mode); }
    public String serverCode() { return code == null || code.isBlank() ? "01" : code.trim().toUpperCase(); }
    public boolean keyReady() { return key != null && key.length() >= 16; }
    public int syncEvery() { return syncMinutes == null ? 30 : Math.max(0, syncMinutes); }
    public int days() { return scheduleDays == null ? 3 : Math.min(14, Math.max(1, scheduleDays)); }
}
