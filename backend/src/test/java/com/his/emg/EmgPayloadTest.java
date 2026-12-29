package com.his.emg;

import com.his.emg.EmgEntities.Bill;
import com.his.emg.EmgPayload.ManifestRow;
import com.his.emg.EmgPayload.UItem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 离线应急：模式开关、单号缺号、收费单摘要、收费员 × 支付方式汇总、可上传条件。 */
class EmgPayloadTest {
    @Test
    void modeFilter() {
        assertTrue(EmgModeFilter.allowed(true, "/api/auth/login"));
        assertTrue(EmgModeFilter.allowed(true, "/api/emg/local/bills"));
        assertTrue(EmgModeFilter.allowed(true, "/api/public/emg/mode"));
        assertFalse(EmgModeFilter.allowed(true, "/api/billing/settlements"));
        assertFalse(EmgModeFilter.allowed(true, "/api/emg/admin/batches"));
        assertTrue(EmgModeFilter.allowed(true, "/assets/app.js"));
        assertFalse(EmgModeFilter.allowed(false, "/api/emg/local/bills"));
        assertTrue(EmgModeFilter.allowed(false, "/api/emg/admin/batches"));
        assertTrue(EmgModeFilter.allowed(false, "/api/billing/settlements"));
    }

    @Test
    void gaps() {
        List<String> got = List.of("YJ01000001", "YJ01000002", "YJ01000005", "YJ02000003", "BAD");
        assertEquals(1, EmgPayload.seqOf("YJ01000001", "YJ", "01"));
        assertEquals(-1, EmgPayload.seqOf("YJ02000001", "YJ", "01"));
        assertEquals(List.of("YJ01000003", "YJ01000004", "YJ01000006"), EmgPayload.gaps(got, "YJ", "01", "YJ01000001", "YJ01000006", 6, 10));
        assertEquals(3, EmgPayload.gapCount(got, "YJ", "01", "YJ01000001", "YJ01000006"));
        assertEquals(List.of("YJ01000003"), EmgPayload.gaps(got, "YJ", "01", "YJ01000001", "YJ01000006", 6, 1));
        assertEquals(0, EmgPayload.gapCount(got, "YJ", "01", null, null));
    }

    @Test
    void checksumStableAndSensitive() {
        LocalDateTime t = LocalDateTime.of(2027, 1, 5, 9, 30, 15);
        UItem a = new UItem(1L, "DRUG", "D001", "阿莫西林", null, null, "粒", "WESTERN", new BigDecimal("0.5"), new BigDecimal("24"), new BigDecimal("12.00"), 400L, 1, t, "吴刚");
        UItem b = new UItem(2L, "CHARGE", "C001", "诊查费", null, null, "次", "CONSULT", new BigDecimal("10"), BigDecimal.ONE, new BigDecimal("10"), null, 0, null, null);
        String s1 = EmgPayload.checksum("YJ01000001", new BigDecimal("22"), "CASH", "PAID", t, null, List.of(a, b));
        String s2 = EmgPayload.checksum("YJ01000001", new BigDecimal("22.00"), "CASH", "PAID", t, null, List.of(b, a));
        assertEquals(s1, s2);   // 顺序、小数位写法不影响
        assertNotEquals(s1, EmgPayload.checksum("YJ01000001", new BigDecimal("22"), "MOBILE", "PAID", t, null, List.of(a, b)));
        UItem a2 = new UItem(1L, "DRUG", "D001", "阿莫西林", null, null, "粒", "WESTERN", new BigDecimal("0.5"), new BigDecimal("23"), new BigDecimal("11.50"), 400L, 1, t, "吴刚");
        assertNotEquals(s1, EmgPayload.checksum("YJ01000001", new BigDecimal("22"), "CASH", "PAID", t, null, List.of(a2, b)));
        assertEquals(64, s1.length());
    }

    private static Bill bill(String cashier, String method, String status, String total) {
        Bill b = new Bill();
        b.setCashierId(1L); b.setCashierName(cashier); b.setPayMethod(method); b.setStatus(status); b.setTotal(new BigDecimal(total));
        b.setUploadStatus("LOCAL"); b.setDispenseStatus("NONE");
        return b;
    }

    @Test
    void manifestAndUploadable() {
        List<ManifestRow> m = EmgPayload.manifest(List.of(bill("周敏", "CASH", "PAID", "10.00"), bill("周敏", "CASH", "PAID", "25.50"),
                bill("周敏", "CASH", "REFUNDED", "8.00"), bill("周敏", "MOBILE", "PAID", "100.00")));
        assertEquals(2, m.size());
        ManifestRow cash = m.stream().filter(r -> "CASH".equals(r.payMethod())).findFirst().orElseThrow();
        assertEquals(2, cash.paidCount());
        assertEquals(0, new BigDecimal("35.50").compareTo(cash.paidAmount()));
        assertEquals(1, cash.refundCount());
        assertEquals(0, new BigDecimal("8.00").compareTo(cash.refundAmount()));
        Bill pending = bill("周敏", "CASH", "PAID", "5");
        pending.setDispenseStatus("PENDING");
        assertFalse(EmgLocalService.uploadable(pending));          // 有药未发
        pending.setStatus("REFUNDED");
        assertTrue(EmgLocalService.uploadable(pending));           // 已退费可以上传（对账用）
        Bill up = bill("周敏", "CASH", "PAID", "5");
        up.setUploadStatus("UPLOADED");
        assertFalse(EmgLocalService.uploadable(up));
    }
}
