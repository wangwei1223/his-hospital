package com.his.ext;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.Locale;
import java.util.Set;

/**
 * 接口日志脱敏：证件号、手机号、付款码等只保留首尾，姓名只保留姓。
 * 非 JSON 内容整体截断保存。日志最长 32 KB。
 */
public final class PayloadMasker {
    static final int MAX = 32 * 1024;
    private static final Set<String> NUMBERS = Set.of("certno", "mdtrt_cert_no", "card_sn", "auth_code", "id_no", "idno",
            "tel", "mob", "mobile", "phone", "buyer_phone", "psn_cert_no", "bank_card");
    private static final Set<String> NAMES = Set.of("psn_name", "buyer_name", "name_of_patient", "patient_name", "insu_psn_name");
    private static final Set<String> NESTED = Set.of("biz_content");
    private static final Set<String> TEXTS = Set.of("addr", "address", "buyer_address");
    // 字段名统一去掉下划线、转小写后比较：报文里的 psn_name 与 HIS 对象里的 psnName 按同一规则脱敏
    private static final Set<String> NUMBER_KEYS = normalized(NUMBERS), NAME_KEYS = normalized(NAMES),
            NESTED_KEYS = normalized(NESTED), TEXT_KEYS = normalized(TEXTS);

    private static Set<String> normalized(Set<String> keys) {
        return Set.copyOf(keys.stream().map(PayloadMasker::norm).toList());
    }

    private static String norm(String key) {
        return key.replace("_", "").toLowerCase(Locale.ROOT);
    }

    private PayloadMasker() {}

    public static String mask(JsonMapper json, String body) {
        if (body == null) return null;
        if (body.startsWith("MSH|")) return cut(hl7(body));
        try {
            JsonNode n = json.readTree(body);
            if (n != null && n.isContainer()) {
                walk(json, n);
                return cut(json.writeValueAsString(n));
            }
        } catch (RuntimeException ignored) {
            // 不是 JSON：按原文截断
        }
        return cut(body);
    }

    /** 已解析的对象（如联调演练展示给操作员的结果）按同样规则脱敏，返回脱敏后的副本。 */
    public static JsonNode maskTree(JsonMapper json, Object value) {
        if (value == null) return null;
        JsonNode n = json.valueToTree(value);
        if (n != null && n.isContainer()) walk(json, n);
        return n;
    }

    private static void walk(JsonMapper json, JsonNode n) {
        if (n instanceof ObjectNode o) {
            for (String k : o.propertyNames()) {
                JsonNode v = o.get(k);
                String key = norm(k);
                if (v.isValueNode() && !v.isNull()) {
                    String s = v.asString();
                    if (NESTED_KEYS.contains(key) && v.isString()) o.put(k, nested(json, s));
                    else if (NUMBER_KEYS.contains(key)) o.put(k, number(s));
                    else if (NAME_KEYS.contains(key)) o.put(k, name(s));
                    else if (TEXT_KEYS.contains(key)) o.put(k, s.isEmpty() ? s : s.charAt(0) + "***");
                } else {
                    walk(json, v);
                }
            }
        } else if (n instanceof ArrayNode a) {
            a.forEach(x -> walk(json, x));
        }
    }

    /** 业务内容以 JSON 字符串嵌套在报文中（如发票 biz_content）：解析后同样脱敏。 */
    private static String nested(JsonMapper json, String s) {
        try {
            JsonNode n = json.readTree(s);
            if (n == null || !n.isContainer()) return s;
            walk(json, n);
            return json.writeValueAsString(n);
        } catch (RuntimeException e) {
            return s;
        }
    }

    /** HL7 v2 报文：PID-5 姓名只留姓，PID-11 地址、PID-13 电话、PID-19 证件号脱敏。 */
    static String hl7(String body) {
        StringBuilder out = new StringBuilder(body.length());
        for (String seg : body.split("\r", -1)) {
            if (seg.startsWith("PID|")) {
                String[] f = seg.split("\\|", -1);
                if (f.length > 5 && !f[5].isEmpty()) {
                    String[] c = f[5].split("\\^", -1);
                    c[0] = name(c[0]);
                    for (int i = 1; i < c.length; i++) c[i] = c[i].isEmpty() ? c[i] : "*";
                    f[5] = String.join("^", c);
                }
                if (f.length > 11 && !f[11].isEmpty()) f[11] = f[11].charAt(0) + "***";
                if (f.length > 13 && !f[13].isEmpty()) f[13] = number(f[13]);
                if (f.length > 19 && !f[19].isEmpty()) f[19] = number(f[19]);
                seg = String.join("|", f);
            }
            if (!out.isEmpty()) out.append('\r');
            out.append(seg);
        }
        return out.toString();
    }

    static String number(String s) {
        if (s.length() <= 4) return "*".repeat(s.length());
        if (s.length() <= 8) return s.substring(0, 2) + "*".repeat(s.length() - 4) + s.substring(s.length() - 2);
        return s.substring(0, 3) + "*".repeat(s.length() - 7) + s.substring(s.length() - 4);
    }

    static String name(String s) {
        return s.isEmpty() ? s : s.charAt(0) + "*".repeat(Math.max(1, s.length() - 1));
    }

    private static String cut(String s) {
        return s.length() > MAX ? s.substring(0, MAX) + "…(truncated)" : s;
    }
}
