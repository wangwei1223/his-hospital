package com.his.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.system.entity.Permission;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface PermissionMapper extends BaseMapper<Permission> {
    /** 用户经由有效角色获得、且与角色类型匹配的权限（防止越类授权）。 */
    @Select("SELECT DISTINCT p.code FROM sys_permission p " +
            "JOIN sys_role_permission rp ON rp.perm_code = p.code " +
            "JOIN sys_role r ON r.id = rp.role_id AND r.deleted = 0 AND r.status = 1 AND r.role_kind = p.grant_kind " +
            "JOIN sys_user_role ur ON ur.role_id = r.id WHERE ur.user_id = #{userId}")
    List<String> selectCodesByUser(@Param("userId") Long userId);
}
