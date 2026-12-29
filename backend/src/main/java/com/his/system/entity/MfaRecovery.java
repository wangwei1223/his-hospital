package com.his.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 双因素恢复码（一次性，只存摘要）。 */
@Data
@TableName("sys_mfa_recovery")
public class MfaRecovery {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long userId;
    private String codeHash;
    private LocalDateTime usedAt;
    private LocalDateTime revokedAt;
    private LocalDateTime createdAt;
}
