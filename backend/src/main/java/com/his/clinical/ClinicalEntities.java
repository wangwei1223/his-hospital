package com.his.clinical;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 临床业务实体：诊断、处方、检查检验 / 处置申请、组套、配伍禁忌规则。门诊和以后的住院共用。 */
public final class ClinicalEntities {
    private ClinicalEntities() {}

    public static final String OPD = "OPD";

    @Data @EqualsAndHashCode(callSuper = true) @TableName("cln_diagnosis")
    public static class VisitDiagnosis extends BaseEntity {
        private String visitType;
        private Long visitId;
        private Long patientId;
        private String diagCode;
        private String diagName;
        private String diagNameEn;
        private Integer isMain;
        private Integer suspected;
        private Integer sortNo;
        private Long doctorId;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("cln_prescription")
    public static class Prescription extends BaseEntity {
        public static final String DRAFT = "DRAFT", SUBMITTED = "SUBMITTED", CANCELLED = "CANCELLED";
        public static final String WESTERN = "WESTERN", HERBAL = "HERBAL";
        private String rxNo;
        private String visitType;
        private Long visitId;
        private Long patientId;
        private Long deptId;
        private Long doctorId;
        private String doctorName;
        private String rxKind;
        private String rxType;
        private String status;
        private String diagnosisText;
        private BigDecimal weightKg;
        private String herbForm;
        private Integer herbDoses;
        private String decoction;
        private String herbFrequency;
        private String herbUsage;
        private BigDecimal totalAmount;
        private String alerts;
        private LocalDateTime submittedAt;
        private LocalDateTime cancelledAt;
        private Long cancelledBy;
        private String cancelReason;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("cln_prescription_item")
    public static class PrescriptionItem extends BaseEntity {
        private Long rxId;
        private Integer sortNo;
        private Integer groupNo;
        private String drugCode;
        private String drugName;
        private String spec;
        private BigDecimal dose;
        private String doseUnit;
        private String route;
        private String frequency;
        private Integer days;
        private BigDecimal qty;
        private String unit;
        private BigDecimal unitPrice;
        private BigDecimal amount;
        private Integer skinTest;
        private String decoctMethod;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("cln_request")
    public static class Request extends BaseEntity {
        public static final String SUBMITTED = "SUBMITTED", CANCELLED = "CANCELLED";
        private String reqNo;
        private String visitType;
        private Long visitId;
        private Long patientId;
        private Long deptId;
        private Long doctorId;
        private String doctorName;
        private String requestType;
        private Long execDeptId;
        private String specimen;
        private String clinicalNote;
        private String diagnosisText;
        private String status;
        private BigDecimal totalAmount;
        private LocalDateTime submittedAt;
        private LocalDateTime cancelledAt;
        private Long cancelledBy;
        private String cancelReason;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("cln_request_item")
    public static class RequestItem extends BaseEntity {
        private Long requestId;
        private Integer sortNo;
        private String itemCode;
        private String itemName;
        private String itemNameEn;
        private BigDecimal qty;
        private String unit;
        private BigDecimal amount;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("cln_order_set")
    public static class OrderSet extends BaseEntity {
        private String kind;
        private String name;
        private String nameEn;
        private String pinyin;
        private String scope;
        private Long ownerId;
        private Long deptId;
        private String content;
        private Integer status;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("rul_interaction")
    public static class InteractionRule extends BaseEntity {
        @TableField("a_kind") private String firstKind;
        @TableField("a_value") private String firstValue;
        @TableField("b_kind") private String secondKind;
        @TableField("b_value") private String secondValue;
        private String severity;
        private String description;
        private String descriptionEn;
        private Integer status;
    }

    @Mapper public interface DiagnosisMapper extends BaseMapper<VisitDiagnosis> {
        @Update("UPDATE cln_diagnosis SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }
    @Mapper public interface PrescriptionMapper extends BaseMapper<Prescription> {
        @Update("UPDATE cln_prescription SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }
    @Mapper public interface PrescriptionItemMapper extends BaseMapper<PrescriptionItem> {}
    @Mapper public interface RequestMapper extends BaseMapper<Request> {
        @Update("UPDATE cln_request SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }
    @Mapper public interface RequestItemMapper extends BaseMapper<RequestItem> {}
    @Mapper public interface OrderSetMapper extends BaseMapper<OrderSet> {}
    @Mapper public interface InteractionMapper extends BaseMapper<InteractionRule> {}
}
