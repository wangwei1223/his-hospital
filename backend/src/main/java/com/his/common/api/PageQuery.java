package com.his.common.api;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.Data;

@Data
public class PageQuery {
    private long page = 1;
    private long size = 20;
    public <T> Page<T> toPage() { return new Page<>(Math.max(page, 1), Math.min(Math.max(size, 1), 200)); }
}
