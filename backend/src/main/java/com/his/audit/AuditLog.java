package com.his.audit;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_audit_log")
public class AuditLog {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long orgId;
    private Long userId;
    private String username;
    private String action;
    private String module;
    private String targetType;
    private String targetId;
    private String detail;
    private String ip;
    private String userAgent;
    private Integer success;
    private String errorMsg;
    private LocalDateTime createdAt;
    /** 哈希链（V41 起）：连续序号、上一条摘要、本条摘要 */
    private Long chainSeq;
    private String prevHash;
    private String rowHash;
}
