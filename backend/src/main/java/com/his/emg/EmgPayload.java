package com.his.emg;

import com.his.emg.EmgEntities.*;
import com.his.system.service.EmergencyAccountService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 主系统与应急服务器之间传输的数据（快照、上传）及共用规则。 */
public final class EmgPayload {
    private EmgPayload() {}

    public static final String KEY_HEADER = "X-Emg-Key";
    public static final String BILL_PREFIX = "YJ", VISIT_PREFIX = "YG", BATCH_PREFIX = "SC";
    public static final List<String> PAY_METHODS = List.of("CASH", "MOBILE", "CARD", "OTHER");
    public static final List<String> SYNC_DICTS = List.of("GENDER", "TITLE", "FEE_CATEGORY", "ID_TYPE");

    // ---------------------------------------------------------------- 快照（EMG-01）
    public record Snapshot(String serverCode, LocalDateTime generatedAt, List<SnapDept> depts, List<SnapStaff> staff, List<SnapDict> dicts,
                           List<SnapItem> items, List<SnapStock> stock, List<SnapPatient> patients, List<SnapSchedule> schedules,
                           EmergencyAccountService.Accounts accounts, com.his.org.Institution institution) {
        public String counts() {
            return "depts=" + depts.size() + ",staff=" + staff.size() + ",items=" + items.size() + ",stock=" + stock.size() + ",patients=" + patients.size()
                    + ",schedules=" + schedules.size() + ",users=" + accounts.users().size();
        }
    }

    // ---------------------------------------------------------------- 上传（EMG-03）
    public record UPatient(Long id, Long mainPatientId, String name, String genderCode, LocalDate birthDate, String idNoEnc, String idNoHash, String phoneEnc,
                           String phoneHash) {}
    public record UVisit(Long id, String visitNo, Long patientId, Long deptId, Long doctorId, Long scheduleId, String clinicType, LocalDateTime visitAt,
                         Long operatorId, String operatorName, String status) {}
    public record UItem(Long id, String kind, String itemCode, String itemName, String itemNameEn, String spec, String unit, String feeCategory,
                        BigDecimal price, BigDecimal qty, BigDecimal amount, Long pharmacyId, Integer dispensed, LocalDateTime dispensedAt,
                        String dispensedByName) {}
    public record UBill(Long id, String billNo, Long patientId, Long visitId, Long deptId, Long doctorId, BigDecimal total, String payMethod, String payRef,
                        String status, LocalDateTime paidAt, Long cashierId, String cashierName, LocalDateTime refundedAt, String refundByName,
                        String refundReason, String dispenseStatus, String checksum, List<UItem> items) {}
    public record ManifestRow(Long cashierId, String cashierName, String payMethod, int paidCount, BigDecimal paidAmount, int refundCount,
                              BigDecimal refundAmount) {}
    public record Upload(String serverCode, String batchNo, LocalDateTime sentAt, String uploaderName, int issuedCount, String billMin, String billMax,
                         List<ManifestRow> manifest, List<UPatient> patients, List<UVisit> visits, List<UBill> bills) {}
    public record UploadResult(String batchNo, int accepted, int duplicates, List<String> conflicts) {}

    // ---------------------------------------------------------------- 规则
    public static String no(String prefix, String serverCode, String seq) { return prefix + serverCode + seq; }

    /** 单号末尾的流水号；格式不符返回 -1。 */
    public static long seqOf(String no, String prefix, String serverCode) {
        String p = prefix + serverCode;
        if (no == null || !no.startsWith(p)) return -1;
        try { return Long.parseLong(no.substring(p.length())); } catch (NumberFormatException e) { return -1; }
    }

    /** 缺号：从最小到最大号之间没有收到的流水号（最多列出 limit 个）。 */
    public static List<String> gaps(Collection<String> received, String prefix, String serverCode, String min, String max, int width, int limit) {
        long lo = seqOf(min, prefix, serverCode), hi = seqOf(max, prefix, serverCode);
        List<String> out = new ArrayList<>();
        if (lo < 0 || hi < lo) return out;
        Set<Long> got = new HashSet<>();
        for (String r : received) { long s = seqOf(r, prefix, serverCode); if (s >= 0) got.add(s); }
        for (long s = lo; s <= hi && out.size() < limit; s++)
            if (!got.contains(s)) out.add(prefix + serverCode + String.format("%0" + width + "d", s));
        return out;
    }

    public static int gapCount(Collection<String> received, String prefix, String serverCode, String min, String max) {
        long lo = seqOf(min, prefix, serverCode), hi = seqOf(max, prefix, serverCode);
        if (lo < 0 || hi < lo) return 0;
        Set<Long> got = new HashSet<>();
        for (String r : received) { long s = seqOf(r, prefix, serverCode); if (s >= lo && s <= hi) got.add(s); }
        return (int) (hi - lo + 1 - got.size());
    }

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static String ts(LocalDateTime t) { return t == null ? "" : t.format(TS); }
    private static String n(BigDecimal v, int scale) { return v == null ? "" : v.setScale(scale, RoundingMode.HALF_UP).toPlainString(); }

    /** 收费单内容摘要：重复上传时判断是否同一张单、传输中是否被改动。 */
    public static String checksum(String billNo, BigDecimal total, String payMethod, String status, LocalDateTime paidAt, LocalDateTime refundedAt,
                                  List<UItem> items) {
        StringBuilder b = new StringBuilder().append(billNo).append('|').append(n(total, 2)).append('|').append(payMethod).append('|').append(status)
                .append('|').append(ts(paidAt)).append('|').append(ts(refundedAt));
        items.stream().sorted(Comparator.comparing(UItem::kind).thenComparing(UItem::itemCode).thenComparing(i -> n(i.qty(), 4)))
                .forEach(i -> b.append('|').append(i.kind()).append(':').append(i.itemCode()).append(':').append(n(i.qty(), 4)).append(':')
                        .append(n(i.amount(), 2)).append(':').append(i.pharmacyId() == null ? "" : i.pharmacyId()).append(':')
                        .append(Integer.valueOf(1).equals(i.dispensed()) ? 1 : 0));
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(b.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(h);
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** 常量时间比较同步密钥。 */
    public static boolean keyOk(EmgProps p, String given) {
        if (!p.keyReady() || given == null) return false;
        return MessageDigest.isEqual(p.key().getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }

    /** 按收费员 × 支付方式汇总（应急端申报 / 两端对账共用）。 */
    public static List<ManifestRow> manifest(List<Bill> bills) {
        Map<String, ManifestRow> m = new TreeMap<>();
        for (Bill b : bills) {
            String k = (b.getCashierName() == null ? "" : b.getCashierName()) + "|" + b.getCashierId() + "|" + b.getPayMethod();
            ManifestRow r = m.getOrDefault(k, new ManifestRow(b.getCashierId(), b.getCashierName(), b.getPayMethod(), 0, BigDecimal.ZERO, 0, BigDecimal.ZERO));
            boolean refunded = "REFUNDED".equals(b.getStatus());
            m.put(k, new ManifestRow(r.cashierId(), r.cashierName(), r.payMethod(), r.paidCount() + (refunded ? 0 : 1),
                    refunded ? r.paidAmount() : r.paidAmount().add(b.getTotal()), r.refundCount() + (refunded ? 1 : 0),
                    refunded ? r.refundAmount().add(b.getTotal()) : r.refundAmount()));
        }
        return new ArrayList<>(m.values());
    }
}
