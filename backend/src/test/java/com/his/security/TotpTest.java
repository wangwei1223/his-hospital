package com.his.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class TotpTest {
    /** RFC 6238 附录 B 的 SHA1 测试密钥 "12345678901234567890"。 */
    private static final String RFC_SECRET = Totp.base32("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

    @Test
    void rfc6238Vectors() {
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", RFC_SECRET);
        // RFC 给出 8 位码，6 位取后 6 位
        assertEquals("287082", Totp.code(RFC_SECRET, Totp.step(59_000L)));
        assertEquals("081804", Totp.code(RFC_SECRET, Totp.step(1_111_111_109_000L)));
        assertEquals("050471", Totp.code(RFC_SECRET, Totp.step(1_111_111_111_000L)));
        assertEquals("005924", Totp.code(RFC_SECRET, Totp.step(1_234_567_890_000L)));
        assertEquals("279037", Totp.code(RFC_SECRET, Totp.step(2_000_000_000_000L)));
    }

    @Test
    void matchWindowAndFormat() {
        long now = Totp.step(1_234_567_890_000L);
        String prev = Totp.code(RFC_SECRET, now - 1), next = Totp.code(RFC_SECRET, now + 1), far = Totp.code(RFC_SECRET, now + 3);
        assertEquals(now, Totp.match(RFC_SECRET, "005924", now, 1));
        assertEquals(now, Totp.match(RFC_SECRET, " 005 924 ", now, 1));
        assertEquals(now - 1, Totp.match(RFC_SECRET, prev, now, 1));
        assertEquals(now + 1, Totp.match(RFC_SECRET, next, now, 1));
        assertEquals(-1, Totp.match(RFC_SECRET, far, now, 1));
        assertEquals(-1, Totp.match(RFC_SECRET, "12345", now, 1));
        assertEquals(-1, Totp.match(RFC_SECRET, "abcdef", now, 1));
        assertEquals(-1, Totp.match(RFC_SECRET, null, now, 1));
    }

    @Test
    void secretAndUri() {
        String s = Totp.newSecret();
        assertEquals(32, s.length());
        assertArrayEquals(Totp.unbase32(s), Totp.unbase32(s.toLowerCase()));
        assertEquals(20, Totp.unbase32(s).length);
        String uri = Totp.uri("HIS-演示医院", "devadmin", s);
        assertTrue(uri.startsWith("otpauth://totp/HIS-%E6%BC%94"));
        assertTrue(uri.contains("secret=" + s) && uri.contains("digits=6") && uri.contains("period=30"));
        assertFalse(uri.contains("+"));
        assertEquals(20, Totp.unbase32("HISDEMOMFADEVONLYSECRET234567ABC").length);
    }
}
