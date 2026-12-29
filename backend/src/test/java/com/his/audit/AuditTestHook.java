package com.his.audit;

import com.his.common.crypto.SmCrypto;

/** 测试用：用测试密钥计算审计链摘要。 */
public final class AuditTestHook {
    private AuditTestHook() {}
    private static final SmCrypto CRYPTO = new SmCrypto(new com.his.common.crypto.CryptoProperties("0123456789abcdeffedcba9876543210", "test-key"));
    public static String hash(AuditLog l) { return AuditService.rowHash(CRYPTO, l); }
}
