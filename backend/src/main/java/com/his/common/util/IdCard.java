package com.his.common.util;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/** 居民身份证号（GB 11643-1999，18 位）校验与解析。 */
public final class IdCard {
    private static final int[] WEIGHTS = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
    private static final char[] CHECK = {'1', '0', 'X', '9', '8', '7', '6', '5', '4', '3', '2'};
    /** 省级行政区划代码（GB/T 2260 前两位），81/82/83 为港澳台居民居住证。 */
    private static final java.util.Set<String> PROVINCES = java.util.Set.of(
            "11", "12", "13", "14", "15", "21", "22", "23", "31", "32", "33", "34", "35", "36", "37",
            "41", "42", "43", "44", "45", "46", "50", "51", "52", "53", "54", "61", "62", "63", "64", "65",
            "81", "82", "83");
    private IdCard() {}

    public static String normalize(String v) { return v == null ? null : v.trim().toUpperCase(); }

    public static boolean isValid(String raw) {
        String v = normalize(raw);
        if (v == null || !v.matches("\\d{17}[\\dX]")) return false;
        if (!PROVINCES.contains(v.substring(0, 2))) return false;
        int sum = 0;
        for (int i = 0; i < 17; i++) sum += (v.charAt(i) - '0') * WEIGHTS[i];
        if (CHECK[sum % 11] != v.charAt(17)) return false;
        return birthDate(v) != null;
    }

    public static LocalDate birthDate(String v) {
        try {
            LocalDate d = LocalDate.parse(v.substring(6, 14), DateTimeFormatter.BASIC_ISO_DATE);
            return d.isAfter(LocalDate.now()) ? null : d;
        } catch (DateTimeParseException | StringIndexOutOfBoundsException e) {
            return null;
        }
    }

    /** GB/T 2261.1 性别代码：第 17 位奇数为男（1），偶数为女（2）。 */
    public static String genderCode(String v) {
        return ((v.charAt(16) - '0') % 2 == 1) ? "1" : "2";
    }
}
