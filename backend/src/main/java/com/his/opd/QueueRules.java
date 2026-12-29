package com.his.opd;

import java.util.List;

/** 候诊排序与姓名脱敏规则（纯计算，单元测试覆盖）。 */
public final class QueueRules {
    private QueueRules() {}

    /** 按时签到：按就诊序号排。 */
    public static long onTimeKey(int queueNo) { return queueNo * 1000L; }

    /**
     * 过号或迟到后重新签到：排在当前第 n 位候诊患者之后。
     * @param waitingKeys 当前候诊患者的排序值（升序）
     */
    public static long rejoinKey(List<Long> waitingKeys, int n, int queueNo) {
        if (waitingKeys.isEmpty()) return onTimeKey(queueNo);
        int k = Math.max(0, n);
        if (waitingKeys.size() <= k) return waitingKeys.getLast() + 1000;
        if (k == 0) return waitingKeys.getFirst() - 1;
        long a = waitingKeys.get(k - 1), b = waitingKeys.get(k);
        // 两者之间有空位取中间值；没有空位则与前一位同值，再按签到时间先后
        return b - a > 1 ? a + (b - a) / 2 : a;
    }

    /** 优先：排到所有候诊患者最前面。 */
    public static long priorityKey(List<Long> waitingKeys, int queueNo) {
        return waitingKeys.isEmpty() ? onTimeKey(queueNo) : waitingKeys.getFirst() - 1;
    }

    /**
     * 叫号屏显示的姓名：两个字"张*"，三个字及以上保留首尾"张*丰"、"欧**娜"；
     * 拉丁字母姓名每个词只留首字母"W*** F***"。
     */
    public static String maskName(String name) {
        if (name == null || name.isBlank()) return "*";
        String n = name.trim();
        if (n.matches("[A-Za-z .'-]+")) {
            StringBuilder sb = new StringBuilder();
            for (String w : n.split("\\s+")) {
                if (w.isEmpty()) continue;
                if (!sb.isEmpty()) sb.append(' ');
                sb.append(w.charAt(0)).append("***");
            }
            return sb.toString();
        }
        int len = n.codePointCount(0, n.length());
        String first = new String(Character.toChars(n.codePointAt(0)));
        if (len == 1) return first;
        if (len == 2) return first + "*";
        String last = new String(Character.toChars(n.codePointBefore(n.length())));
        return first + "*".repeat(len - 2) + last;
    }
}
