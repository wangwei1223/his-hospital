package com.his.common.tx;

import java.util.function.Supplier;

/**
 * 试运行标记：批量导入的"校验"阶段在事务中真实执行后整体回滚。
 * 试运行期间，原本在独立事务中提交的副作用（如流水号）改为随当前事务回滚，避免校验消耗编号。
 */
public final class DryRun {
    private static final ThreadLocal<Boolean> ACTIVE = new ThreadLocal<>();

    private DryRun() {}

    public static boolean active() { return Boolean.TRUE.equals(ACTIVE.get()); }

    public static <T> T run(boolean dryRun, Supplier<T> body) {
        Boolean prev = ACTIVE.get();
        ACTIVE.set(dryRun);
        try {
            return body.get();
        } finally {
            if (prev == null) ACTIVE.remove(); else ACTIVE.set(prev);
        }
    }
}
