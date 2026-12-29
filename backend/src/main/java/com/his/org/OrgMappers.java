package com.his.org;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

public final class OrgMappers {
    private OrgMappers() {}
    @Mapper public interface InstitutionMapper extends BaseMapper<Institution> {}
    @Mapper public interface DeptMapper extends BaseMapper<Dept> {}
    @Mapper public interface StaffMapper extends BaseMapper<Staff> {}
}
