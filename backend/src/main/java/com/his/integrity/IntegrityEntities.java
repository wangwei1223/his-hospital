package com.his.integrity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

public final class IntegrityEntities {
    private IntegrityEntities() {}

    /** 单据封签。每张单据一行，重新封签时更新。 */
    @Data
    @EqualsAndHashCode(callSuper = true)
    @TableName("itg_seal")
    public static class Seal extends BaseEntity {
        public static final String ACTIVE = "ACTIVE", VOID = "VOID";
        private String bizType;
        private Long bizId;
        private String members;
        private String seal;
        private String status;
        private Integer baseline;
        private LocalDateTime sealedAt;
        private LocalDateTime voidAt;
        private String voidReason;
    }

    /** 完整性校验记录（只增不改）。 */
    @Data
    @TableName("itg_check_run")
    public static class CheckRun {
        public static final String BASELINE = "BASELINE", NIGHTLY = "NIGHTLY", MANUAL = "MANUAL";
        @TableId(type = IdType.ASSIGN_ID)
        private Long id;
        private Long orgId;
        private String kind;
        private LocalDateTime startedAt;
        private LocalDateTime finishedAt;
        private Integer ok;
        private Long auditLastSeq;
        private String auditLastHash;
        private String summary;
        private Long operatorId;
        private String operatorName;
        private LocalDateTime createdAt;
    }
}
