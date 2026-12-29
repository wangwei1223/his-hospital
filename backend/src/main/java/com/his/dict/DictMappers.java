package com.his.dict;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

public final class DictMappers {
    private DictMappers() {}
    @Mapper public interface DictTypeMapper extends BaseMapper<DictType> {}
    @Mapper public interface DictItemMapper extends BaseMapper<DictItem> {}
}
