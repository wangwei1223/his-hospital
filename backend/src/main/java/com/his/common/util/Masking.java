package com.his.common.util;

/** 界面脱敏显示。 */
public final class Masking {
    private Masking() {}

    /** 身份证号：保留前 3 位、后 4 位。 */
    public static String idNo(String v) { return keep(v, 3, 4); }
    /** 手机号：保留前 3 位、后 4 位。 */
    public static String phone(String v) { return keep(v, 3, 4); }
    /** 地址：保留前 6 个字。 */
    public static String address(String v) {
        if (v == null || v.length() <= 6) return v;
        return v.substring(0, 6) + "****";
    }

    private static String keep(String v, int head, int tail) {
        if (v == null || v.isEmpty()) return v;
        if (v.length() <= head + tail) return "*".repeat(v.length());
        return v.substring(0, head) + "*".repeat(v.length() - head - tail) + v.substring(v.length() - tail);
    }
}
