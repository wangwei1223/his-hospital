package com.his.common.util;

import net.sourceforge.pinyin4j.PinyinHelper;
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType;
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat;
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType;

/** 拼音首码，用于字典与患者检索（如“内科” → NK）。 */
public final class Pinyin {
    private static final HanyuPinyinOutputFormat FMT = new HanyuPinyinOutputFormat();
    static {
        FMT.setCaseType(HanyuPinyinCaseType.UPPERCASE);
        FMT.setToneType(HanyuPinyinToneType.WITHOUT_TONE);
    }
    private Pinyin() {}

    public static String initials(String text) {
        if (text == null) return null;
        StringBuilder sb = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (Character.isLetterOrDigit(c) && c < 128) {
                sb.append(Character.toUpperCase(c));
                continue;
            }
            try {
                String[] py = PinyinHelper.toHanyuPinyinStringArray(c, FMT);
                if (py != null && py.length > 0 && !py[0].isEmpty()) sb.append(py[0].charAt(0));
            } catch (Exception ignored) {
                // 非汉字字符忽略
            }
        }
        return sb.length() > 50 ? sb.substring(0, 50) : sb.toString();
    }
}
