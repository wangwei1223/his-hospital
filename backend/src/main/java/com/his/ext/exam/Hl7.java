package com.his.ext.exam;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 最小的 HL7 v2.5.1 报文编解码（ER7 竖线格式）：段以 \r 分隔，字段 |，组件 ^，重复 ~，转义 \，子组件 &。
 * 只实现检查检验对接用到的部分；字段下标与 HL7 规范一致（MSH-1 为字段分隔符本身）。
 */
public final class Hl7 {
    public static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    public static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyyMMdd");
    public static final String VERSION = "2.5.1";

    private Hl7() {}

    // ------------------------------------------------------------------ 转义

    public static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (char c : s.toCharArray()) {
            switch (c) {
                case '\\' -> b.append("\\E\\");
                case '|' -> b.append("\\F\\");
                case '^' -> b.append("\\S\\");
                case '~' -> b.append("\\R\\");
                case '&' -> b.append("\\T\\");
                case '\r' -> { }
                case '\n' -> b.append("\\.br\\");
                default -> b.append(c);
            }
        }
        return b.toString();
    }

    public static String unesc(String s) {
        if (s == null || s.indexOf('\\') < 0) return s;
        return s.replace("\\.br\\", "\n").replace("\\F\\", "|").replace("\\S\\", "^").replace("\\R\\", "~")
                .replace("\\T\\", "&").replace("\\E\\", "\\");
    }

    public static String ts(LocalDateTime t) { return t == null ? "" : t.format(TS); }

    public static LocalDateTime parseTs(String s) {
        if (s == null || s.isBlank()) return null;
        String v = s.length() >= 14 ? s.substring(0, 14) : (s + "00000000000000").substring(0, 14);
        return LocalDateTime.parse(v, TS);
    }

    public static String dt(LocalDate d) { return d == null ? "" : d.format(DT); }

    // ------------------------------------------------------------------ 组装

    /** 一个段：字段按下标放入（下标 1 起）；字段内容由调用方负责转义与组件拼接。 */
    public static final class Seg {
        final String name;
        final List<String> f = new ArrayList<>();

        Seg(String name) { this.name = name; }

        public Seg set(int i, String v) {
            while (f.size() < i) f.add("");
            f.set(i - 1, v == null ? "" : v);
            return this;
        }

        /** 组件：各部分分别转义后以 ^ 连接。 */
        public Seg comp(int i, String... parts) {
            return set(i, String.join("^", Arrays.stream(parts).map(Hl7::esc).toList()).replaceAll("\\^+$", ""));
        }

        public Seg text(int i, String v) { return set(i, esc(v)); }

        String render() {
            if ("MSH".equals(name)) return "MSH|" + String.join("|", f.subList(1, f.size()));
            return name + (f.isEmpty() ? "" : "|" + String.join("|", f));
        }
    }

    public static final class Builder {
        private final List<Seg> segs = new ArrayList<>();

        public Seg seg(String name) {
            Seg s = new Seg(name);
            segs.add(s);
            return s;
        }

        public String build() { return String.join("\r", segs.stream().map(Seg::render).toList()) + "\r"; }
    }

    /** MSH：发送方、接收方、消息类型（如 ORM^O01）、消息控制号。 */
    public static Builder message(String sendApp, String sendFac, String recvApp, String recvFac, String type, String controlId) {
        Builder b = new Builder();
        Seg msh = b.seg("MSH");
        msh.set(1, "|").set(2, "^~\\&").text(3, sendApp).text(4, sendFac).text(5, recvApp).text(6, recvFac)
                .set(7, ts(LocalDateTime.now())).set(9, type).text(10, controlId).set(11, "P").set(12, VERSION).set(18, "UNICODE UTF-8");
        return b;
    }

    // ------------------------------------------------------------------ 解析

    public static final class Msg {
        public final List<Parsed> segments = new ArrayList<>();

        public Parsed first(String name) {
            return segments.stream().filter(s -> s.name.equals(name)).findFirst().orElse(null);
        }

        public List<Parsed> all(String name) { return segments.stream().filter(s -> s.name.equals(name)).toList(); }

        /** 消息类型，如 ORU^R01。 */
        public String type() {
            Parsed m = first("MSH");
            return m == null ? "" : m.raw(9);
        }

        public String controlId() {
            Parsed m = first("MSH");
            return m == null ? "" : m.get(10);
        }
    }

    public static final class Parsed {
        public final String name;
        private final String[] fields;   // fields[0] = 段名

        Parsed(String name, String[] fields) { this.name = name; this.fields = fields; }

        /** 原始字段（未转义）。MSH 的下标已按规范对齐。 */
        public String raw(int i) {
            int idx = "MSH".equals(name) ? i - 1 : i;
            if ("MSH".equals(name) && i == 1) return "|";
            return idx >= 0 && idx < fields.length ? fields[idx] : "";
        }

        /** 字段的第一个组件（已反转义）。 */
        public String get(int i) { return comp(i, 1); }

        /** 字段第 c 个组件（1 起，已反转义）。 */
        public String comp(int i, int c) {
            String[] cs = raw(i).split("\\^", -1);
            return c - 1 < cs.length ? unesc(cs[c - 1].split("~", -1)[0]) : "";
        }

        /** 整个字段反转义（文本类 OBX-5 等）。 */
        public String text(int i) { return unesc(raw(i)); }
    }

    public static Msg parse(String body) {
        if (body == null || !body.startsWith("MSH")) throw new IllegalArgumentException("not an HL7 v2 message");
        Msg m = new Msg();
        for (String line : body.split("[\r\n]+")) {
            if (line.isBlank()) continue;
            String[] fs = line.split("\\|", -1);
            m.segments.add(new Parsed(fs[0], fs));
        }
        return m;
    }

    /** 应答 ACK：AA 接受 / AE 错误。 */
    public static String ack(String sendApp, String recvApp, String origControlId, String code, String text, String trigger) {
        Builder b = message(sendApp, "", recvApp, "", "ACK^" + trigger, "A" + System.nanoTime());
        b.seg("MSA").set(1, code).text(2, origControlId).text(3, text);
        return b.build();
    }
}
