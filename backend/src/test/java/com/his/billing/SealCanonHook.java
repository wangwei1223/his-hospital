package com.his.billing;

import java.util.List;
import java.util.Map;

/** 测试用：访问 SettlementSealSource 的包内规范化方法。 */
public final class SealCanonHook {
    private SealCanonHook() {}
    public static String add(Object... v) { StringBuilder sb = new StringBuilder(); SettlementSealSource.add(sb, v); return sb.toString(); }
    public static Map<String, List<Long>> parse(String m) { return SettlementSealSource.parse(m); }
}
