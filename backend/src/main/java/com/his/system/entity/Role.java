package com.his.system.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_role")
public class Role extends BaseEntity {
    /** 三员及业务角色类型。 */
    public static final String BUSINESS = "BUSINESS", SYS_ADMIN = "SYS_ADMIN", SEC_ADMIN = "SEC_ADMIN", AUDIT_ADMIN = "AUDIT_ADMIN";
    private String code;
    private String name;
    private String nameEn;
    private String roleKind;
    private Integer builtin;
    private String remark;
    private Integer status;
}
