package com.his.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 双因素认证（TOTP）设置。secretEnc 为空表示未启用。 */
@Data
@TableName("sys_user_mfa")
public class UserMfa {
    @TableId(type = IdType.INPUT)
    private Long userId;
    private String secretEnc;
    private LocalDateTime enabledAt;
    private Long lastStep;
    private LocalDateTime resetAt;
    private Long resetBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
