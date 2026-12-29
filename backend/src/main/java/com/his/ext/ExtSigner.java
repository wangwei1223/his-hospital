package com.his.ext;

import com.his.common.crypto.SmCrypto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/**
 * 报文签名（支付、发票）：顶层非空标量字段按键名排序拼成 k=v&k=v，末尾加 &key=密钥，做 HMAC-SM3 取大写十六进制。
 * 数组、对象不参与签名。密钥来自配置；模拟模式下未配置则每次启动随机生成（双方同进程共用）。
 */
@Slf4j
@Component
public class ExtSigner {
    private final Map<ExtSystem, byte[]> keys = new EnumMap<>(ExtSystem.class);

    public ExtSigner(ExtProperties props) {
        keys.put(ExtSystem.PAYMENT, key(props.payment() == null ? null : props.payment().key(), ExtSystem.PAYMENT, props));
        keys.put(ExtSystem.EINVOICE, key(props.einvoice() == null ? null : props.einvoice().key(), ExtSystem.EINVOICE, props));
    }

    private static byte[] key(String configured, ExtSystem s, ExtProperties props) {
        if (configured != null && !configured.isBlank()) return configured.getBytes(StandardCharsets.UTF_8);
        if (!props.isSim(s)) throw new IllegalStateException("his.ext key for " + s + " must be configured in REAL mode");
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        log.info("{} simulator: no signing key configured, using a random key for this run", s);
        return HexFormat.of().formatHex(k).getBytes(StandardCharsets.UTF_8);
    }

    public static String canonical(JsonNode n) {
        Map<String, String> m = new TreeMap<>();
        for (String k : n.propertyNames()) {
            JsonNode v = n.get(k);
            if ("sign".equals(k) || v == null || v.isNull() || v.isContainer()) continue;
            String s = v.asString();
            if (!s.isEmpty()) m.put(k, s);
        }
        StringBuilder b = new StringBuilder();
        m.forEach((k, v) -> b.append(b.isEmpty() ? "" : "&").append(k).append('=').append(v));
        return b.toString();
    }

    public String sign(ExtSystem s, JsonNode n) {
        byte[] key = keys.get(s);
        return SmCrypto.hmacSm3Hex(key, canonical(n) + "&key=" + new String(key, StandardCharsets.UTF_8)).toUpperCase();
    }

    public ObjectNode signed(ExtSystem s, ObjectNode n) {
        n.put("sign", sign(s, n));
        return n;
    }

    /** 常量时间比较，防止计时攻击。 */
    public boolean verify(ExtSystem s, JsonNode n) {
        String given = n.path("sign").asString("");
        return MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), sign(s, n).getBytes(StandardCharsets.UTF_8));
    }
}
