package com.his.print;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

public final class PrintMappers {
    private PrintMappers() {}
    @Mapper public interface TemplateMapper extends BaseMapper<PrintTemplate> {}
    @Mapper public interface HistoryMapper extends BaseMapper<PrintTemplateHistory> {}
}
