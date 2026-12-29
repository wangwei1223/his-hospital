package com.his.common.seq;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Map;

@Mapper
public interface SeqMapper {
    @Select("UPDATE sys_seq SET cur_value = cur_value + 1 WHERE seq_name = #{name} RETURNING prefix, cur_value, width")
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    Map<String, Object> next(@Param("name") String name);
}
