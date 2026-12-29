package com.his.emr;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 住院病案首页：主表（JSON 字段 + 敏感字段密文）、诊断、手术操作、操作记录。 */
public final class FrontPageEntities {
    private FrontPageEntities() {}

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_front_page")
    public static class FrontPage extends BaseEntity {
        private Long admissionId;
        private Long patientId;
        private String status;
        private Long deptId;
        private LocalDateTime dischargedAt;
        private String mainDiagCode;
        private String mainDiagName;
        private BigDecimal totalFee;
        private String data;
        private String secretEnc;
        private String doctorSnapshot;
        private Long submittedBy;
        private String submittedName;
        private LocalDateTime submittedAt;
        private Long codedBy;
        private String codedName;
        private LocalDateTime codedAt;
        private String returnReason;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_fp_diagnosis")
    public static class FpDiagnosis extends BaseEntity {
        private Long frontPageId;
        private Integer seq;
        private String kind;
        private String code;
        private String name;
        private String admitCondition;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_fp_operation")
    public static class FpOperation extends BaseEntity {
        private Long frontPageId;
        private Integer seq;
        private String code;
        private String name;
        private LocalDateTime opDate;
        private Integer opLevel;
        private String surgeon;
        private String assistant1;
        private String assistant2;
        private String incision;
        private String healing;
        private String anesthesia;
        private String anesthetist;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_fp_log")
    public static class FpLog extends BaseEntity {
        private Long frontPageId;
        private String action;
        private String statusAfter;
        private String operatorName;
        private String comment;
    }

    @Mapper public interface FrontPageMapper extends BaseMapper<FrontPage> {}
    @Mapper public interface FpDiagnosisMapper extends BaseMapper<FpDiagnosis> {}
    @Mapper public interface FpOperationMapper extends BaseMapper<FpOperation> {}
    @Mapper public interface FpLogMapper extends BaseMapper<FpLog> {}
}
