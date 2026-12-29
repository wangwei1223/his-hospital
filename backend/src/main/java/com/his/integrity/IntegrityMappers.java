package com.his.integrity;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

public final class IntegrityMappers {
    private IntegrityMappers() {}

    @Mapper public interface SealMapper extends BaseMapper<IntegrityEntities.Seal> {}
    @Mapper public interface CheckRunMapper extends BaseMapper<IntegrityEntities.CheckRun> {}
}
