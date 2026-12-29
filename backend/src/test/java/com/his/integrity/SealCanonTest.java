package com.his.integrity;

import com.his.audit.AuditLog;
import com.his.audit.AuditTestHook;
import com.his.billing.SealCanonHook;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SealCanonTest {
    @Test
    void settlementCanonIsScaleAndPrecisionInsensitive() {
        LocalDateTime t = LocalDateTime.of(2026, 12, 27, 10, 0, 0, 123_456_789);
        String a = SealCanonHook.add(new BigDecimal("12.50"), new BigDecimal("0.00"), t, null, "x");
        String b = SealCanonHook.add(new BigDecimal("12.5"), BigDecimal.ZERO, t.withNano(123_000_000), null, "x");
        assertEquals(a, b);
        assertNotEquals(a, SealCanonHook.add(new BigDecimal("12.51"), BigDecimal.ZERO, t, null, "x"));
        // 长度前缀：字段边界挪动后不相等
        assertNotEquals(SealCanonHook.add("ab", "c"), SealCanonHook.add("a", "bc"));
        assertNotEquals(SealCanonHook.add((Object) null), SealCanonHook.add(""));
    }

    @Test
    void membersRoundTrip() {
        Map<String, List<Long>> m = SealCanonHook.parse("c:1,2,3;p:");
        assertEquals(List.of(1L, 2L, 3L), m.get("c"));
        assertEquals(List.of(), m.get("p"));
        assertTrue(SealCanonHook.parse("").isEmpty());
    }

    @Test
    void auditRowHashCoversEveryField() {
        AuditLog l = new AuditLog();
        l.setId(1L); l.setChainSeq(5L); l.setPrevHash("p"); l.setAction("LOGIN"); l.setModule("AUTH"); l.setUsername("u");
        l.setDetail("d"); l.setSuccess(1); l.setCreatedAt(LocalDateTime.of(2026, 12, 27, 1, 2, 3));
        String h = AuditTestHook.hash(l);
        assertEquals(h, AuditTestHook.hash(l));
        l.setDetail("d2");
        assertNotEquals(h, AuditTestHook.hash(l));
        l.setDetail("d"); l.setPrevHash("q");
        assertNotEquals(h, AuditTestHook.hash(l));
        l.setPrevHash("p"); l.setSuccess(0);
        assertNotEquals(h, AuditTestHook.hash(l));
    }
}
