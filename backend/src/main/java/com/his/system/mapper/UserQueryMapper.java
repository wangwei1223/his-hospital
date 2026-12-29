package com.his.system.mapper;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

@Mapper
public interface UserQueryMapper {
    record UserRow(Long id, String username, String displayName, Long staffId, String staffName, String staffCode,
                   Long deptId, String deptName, String deptNameEn, String status, LocalDateTime lockedUntil,
                   Integer mustChangePwd, LocalDateTime lastLoginAt, String lastLoginIp, String roleNames,
                   String roleNamesEn, LocalDateTime createdAt, Integer mfaEnabled) {}

    @Select("""
        <script>
        SELECT u.id, u.username, u.display_name, u.staff_id, s.name AS staff_name, s.code AS staff_code,
               s.dept_id, d.name AS dept_name, d.name_en AS dept_name_en, u.status, u.locked_until,
               u.must_change_pwd, u.last_login_at, u.last_login_ip,
               (SELECT string_agg(r.name, ',' ORDER BY r.id) FROM sys_role r JOIN sys_user_role ur ON ur.role_id = r.id
                 WHERE ur.user_id = u.id AND r.deleted = 0) AS role_names,
               (SELECT string_agg(COALESCE(r.name_en, r.name), ',' ORDER BY r.id) FROM sys_role r JOIN sys_user_role ur ON ur.role_id = r.id
                 WHERE ur.user_id = u.id AND r.deleted = 0) AS role_names_en,
               u.created_at,
               CAST((SELECT COUNT(*) FROM sys_user_mfa m WHERE m.user_id = u.id AND m.secret_enc IS NOT NULL) AS integer) AS mfa_enabled
          FROM sys_user u
          LEFT JOIN org_staff s ON s.id = u.staff_id
          LEFT JOIN org_dept d ON d.id = s.dept_id
         WHERE u.deleted = 0
         <if test="keyword != null and keyword != ''">
           AND (u.username LIKE CONCAT('%', #{keyword}, '%') OR u.display_name LIKE CONCAT('%', #{keyword}, '%'))
         </if>
         <if test="status != null and status != ''"> AND u.status = #{status} </if>
         ORDER BY u.created_at, u.id
        </script>
        """)
    IPage<UserRow> page(Page<UserRow> page, @Param("keyword") String keyword, @Param("status") String status);
}
