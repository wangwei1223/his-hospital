package com.his.common.api;

import com.baomidou.mybatisplus.core.metadata.IPage;
import java.util.List;
import java.util.function.Function;

/** 分页结果。计数用 int（不是 ID，不走 Long 转字符串的全局规则，前端分页组件需要数字）。 */
public record PageResult<T>(int total, int page, int size, List<T> records) {
    public static <E, T> PageResult<T> of(IPage<E> p, Function<E, T> mapper) {
        return new PageResult<>(Math.toIntExact(p.getTotal()), (int) p.getCurrent(), (int) p.getSize(), p.getRecords().stream().map(mapper).toList());
    }
    public static <T> PageResult<T> of(IPage<T> p) {
        return new PageResult<>(Math.toIntExact(p.getTotal()), (int) p.getCurrent(), (int) p.getSize(), p.getRecords());
    }
    /** 记录已另行转换时使用。 */
    public static <T> PageResult<T> of(IPage<?> p, List<T> records) {
        return new PageResult<>(Math.toIntExact(p.getTotal()), (int) p.getCurrent(), (int) p.getSize(), records);
    }
}
