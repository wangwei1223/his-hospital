package com.his.system.mapper;

import org.apache.ibatis.annotations.*;

import java.util.List;

/** 角色-权限、账号-角色、账号-数据范围 关联表。 */
@Mapper
public interface GrantMapper {
    @Select("SELECT perm_code FROM sys_role_permission WHERE role_id = #{roleId}")
    List<String> selectRolePerms(@Param("roleId") Long roleId);
    @Delete("DELETE FROM sys_role_permission WHERE role_id = #{roleId}")
    void deleteRolePerms(@Param("roleId") Long roleId);
    @Insert("INSERT INTO sys_role_permission (role_id, perm_code) VALUES (#{roleId}, #{code})")
    void insertRolePerm(@Param("roleId") Long roleId, @Param("code") String code);

    @Select("SELECT role_id FROM sys_user_role WHERE user_id = #{userId}")
    List<Long> selectUserRoleIds(@Param("userId") Long userId);
    @Delete("DELETE FROM sys_user_role WHERE user_id = #{userId}")
    void deleteUserRoles(@Param("userId") Long userId);
    @Insert("INSERT INTO sys_user_role (user_id, role_id) VALUES (#{userId}, #{roleId})")
    void insertUserRole(@Param("userId") Long userId, @Param("roleId") Long roleId);
    @Select("SELECT user_id FROM sys_user_role WHERE role_id = #{roleId}")
    List<Long> selectUserIdsByRole(@Param("roleId") Long roleId);

    @Select("SELECT dept_id FROM sys_user_scope WHERE user_id = #{userId}")
    List<Long> selectUserScopes(@Param("userId") Long userId);
    @Delete("DELETE FROM sys_user_scope WHERE user_id = #{userId}")
    void deleteUserScopes(@Param("userId") Long userId);
    @Insert("INSERT INTO sys_user_scope (user_id, dept_id) VALUES (#{userId}, #{deptId})")
    void insertUserScope(@Param("userId") Long userId, @Param("deptId") Long deptId);
}
