package com.his.security;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * 基于时间的动态口令（RFC 6238 TOTP：HMAC-SHA1、30 秒、6 位）。
 * 采用通用算法是为了兼容常见的手机认证器（微信/支付宝小程序、Google/Microsoft Authenticator 等）；
 * 密钥在服务端以 SM4 加密存储。
 */
public final class Totp {
    public static final int DIGITS = 6, PERIOD = 30;
    private static final String B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final SecureRandom RANDOM = new SecureRandom();

    private Totp() {}

    /** 新密钥：160 位随机数，Base32 编码（32 个字符）。 */
    public static String newSecret() {
        byte[] b = new byte[20];
        RANDOM.nextBytes(b);
        return base32(b);
    }

    public static long step(long epochMillis) { return Math.floorDiv(epochMillis / 1000, PERIOD); }

    public static long nowStep() { return step(System.currentTimeMillis()); }

    public static String code(String secretB32, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(unbase32(secretB32), "HmacSHA1"));
            byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int o = h[h.length - 1] & 0x0f;
            int bin = ((h[o] & 0x7f) << 24) | ((h[o + 1] & 0xff) << 16) | ((h[o + 2] & 0xff) << 8) | (h[o + 3] & 0xff);
            return String.format("%06d", bin % 1_000_000);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 在 nowStep 前后 window 个时间步内匹配动态码，返回匹配的时间步；不匹配返回 -1。 */
    public static long match(String secretB32, String code, long nowStep, int window) {
        if (code == null) return -1;
        String c = code.replaceAll("\\s", "");
        if (c.length() != DIGITS || !c.chars().allMatch(Character::isDigit)) return -1;
        long found = -1;
        for (long s = nowStep - window; s <= nowStep + window; s++) {
            // 逐个比较且不提前返回，避免计时差异
            if (MessageDigest.isEqual(code(secretB32, s).getBytes(StandardCharsets.US_ASCII), c.getBytes(StandardCharsets.US_ASCII)) && found < 0)
                found = s;
        }
        return found;
    }

    /** 认证器扫码用的 otpauth:// 地址。 */
    public static String uri(String issuer, String account, String secretB32) {
        String label = enc(issuer) + ":" + enc(account);
        return "otpauth://totp/" + label + "?secret=" + secretB32 + "&issuer=" + enc(issuer)
                + "&algorithm=SHA1&digits=" + DIGITS + "&period=" + PERIOD;
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20"); }

    public static String base32(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int buf = 0, bits = 0;
        for (byte b : data) {
            buf = (buf << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                sb.append(B32.charAt((buf >> (bits - 5)) & 31));
                bits -= 5;
            }
        }
        if (bits > 0) sb.append(B32.charAt((buf << (5 - bits)) & 31));
        return sb.toString();
    }

    public static byte[] unbase32(String s) {
        String t = s.replace("=", "").replace(" ", "").toUpperCase();
        ByteBuffer out = ByteBuffer.allocate(t.length() * 5 / 8);
        int buf = 0, bits = 0;
        for (char ch : t.toCharArray()) {
            int v = B32.indexOf(ch);
            if (v < 0) throw new IllegalArgumentException("bad base32");
            buf = (buf << 5) | v;
            bits += 5;
            if (bits >= 8) {
                out.put((byte) ((buf >> (bits - 8)) & 0xff));
                bits -= 8;
            }
        }
        return out.array();
    }
}
