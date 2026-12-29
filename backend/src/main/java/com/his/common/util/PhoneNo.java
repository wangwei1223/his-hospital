package com.his.common.util;

/**
 * 电话号码校验与规范化。接受：
 * <ul>
 *   <li>手机号：11 位，1 开头、第二位 3–9（可带 +86 / 86 前缀）</li>
 *   <li>固定电话：带区号，0 开头共 10–12 位数字（如 0755-26881234），老年患者常只有固话</li>
 *   <li>境外号码：+ 国家码开头，6–15 位数字（外籍患者）</li>
 * </ul>
 * 规范化后去掉空格、短横线和 +86 前缀，保存、查找、查重都用规范化的值，避免同一号码写法不同查不到。
 */
public final class PhoneNo {
    private PhoneNo() {}

    public static String normalize(String v) {
        if (v == null) return null;
        String s = v.trim().replaceAll("[\\s\\-()（）]", "");
        if (s.startsWith("+86")) s = s.substring(3);
        else if (s.startsWith("0086")) s = s.substring(4);
        else if (s.matches("861[3-9]\\d{9}")) s = s.substring(2);
        return s;
    }

    public static boolean isMobile(String normalized) { return normalized != null && normalized.matches("1[3-9]\\d{9}"); }

    public static boolean isValid(String raw) {
        String s = normalize(raw);
        if (s == null || s.isEmpty()) return false;
        return isMobile(s) || s.matches("0[1-9]\\d{8,10}") || s.matches("\\+[1-9]\\d{5,14}");
    }
}
