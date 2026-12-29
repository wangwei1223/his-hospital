package com.his.system.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_user")
public class User extends BaseEntity {
    public static final String ACTIVE = "ACTIVE", LOCKED = "LOCKED", DISABLED = "DISABLED";
    private String username;
    private String passwordHash;
    private String displayName;
    private Long staffId;
    private String status;
    private Integer failCount;
    private LocalDateTime lockedUntil;
    private Integer mustChangePwd;
    private LocalDateTime pwdChangedAt;
    private LocalDateTime lastLoginAt;
    private String lastLoginIp;
    private String locale;
}
