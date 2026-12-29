package com.his.common.crypto;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 国密密钥配置。生产环境必须通过环境变量注入，不得写入代码仓库。
 * @param sm4Key   SM4 数据加密密钥，32 位十六进制（128 bit）
 * @param hmacKey  HMAC-SM3 检索摘要密钥，任意长度字符串
 */
@ConfigurationProperties(prefix = "his.crypto")
public record CryptoProperties(String sm4Key, String hmacKey) {}
