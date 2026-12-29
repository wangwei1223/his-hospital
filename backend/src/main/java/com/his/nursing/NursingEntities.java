package com.his.nursing;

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

/** 护理文书实体：体温单测量记录、一般护理记录、护理评估。 */
public final class NursingEntities {
    private NursingEntities() {}

    /** 生命体征（体温单）一次测量。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("nur_vital")
    public static class Vital extends BaseEntity {
        private Long admissionId;
        private Long patientId;
        private Long wardId;
        private LocalDateTime measureAt;
        private BigDecimal temperature;
        private String tempSite;
        private BigDecimal tempRetest;
        private Integer pulse;
        private Integer heartRate;
        private Integer respiration;
        private Integer bpSys;
        private Integer bpDia;
        private Integer spo2;
        private Integer painScore;
        private BigDecimal weight;
        private BigDecimal height;
        private Integer intakeMl;
        private Integer outputMl;
        private Integer urineMl;
        private String stool;
        private String event;
        private String remark;
        private Long recorderId;
        private String recorderName;
    }

    /** 一般护理记录。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("nur_record")
    public static class NursingRecord extends BaseEntity {
        public static final String NORMAL = "NORMAL", VOIDED = "VOIDED";
        private Long admissionId;
        private Long patientId;
        private Long wardId;
        private LocalDateTime recordAt;
        private BigDecimal temperature;
        private Integer pulse;
        private Integer respiration;
        private Integer bpSys;
        private Integer bpDia;
        private Integer spo2;
        private String consciousness;
        private Integer intakeMl;
        private Integer outputMl;
        private String content;
        private Long nurseId;
        private String nurseName;
        private String status;
        private String voidReason;
        private Long voidedBy;
        private String voidedName;
        private LocalDateTime voidedAt;
    }

    /** 护理评估记录（入院评估单、Barthel、Braden、Morse、疼痛）。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("nur_assessment")
    public static class Assessment extends BaseEntity {
        public static final String NORMAL = "NORMAL", VOIDED = "VOIDED";
        private Long admissionId;
        private Long patientId;
        private Long wardId;
        private String scaleCode;
        private String triggerCode;
        private LocalDateTime assessAt;
        private BigDecimal score;
        private String levelCode;
        private String answers;
        private String extra;
        private String measures;
        private String measureNote;
        private LocalDateTime nextDueAt;
        private Long nurseId;
        private String nurseName;
        private String status;
        private String voidReason;
        private Long voidedBy;
        private String voidedName;
        private LocalDateTime voidedAt;
    }

    /** 复评规则：量表 + 风险等级 → 复评间隔（小时，空 = 不需要定期复评）、是否必须填写护理措施。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("nur_assess_rule")
    public static class AssessRule extends BaseEntity {
        private String scaleCode;
        private String levelCode;
        private Integer reassessHours;
        private Integer measureRequired;
    }

    @Mapper public interface VitalMapper extends BaseMapper<Vital> {
        @Update("UPDATE nur_vital SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }

    @Mapper public interface NursingRecordMapper extends BaseMapper<NursingRecord> {
        @Update("UPDATE nur_record SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }

    @Mapper public interface AssessmentMapper extends BaseMapper<Assessment> {
        @Update("UPDATE nur_assessment SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }

    @Mapper public interface AssessRuleMapper extends BaseMapper<AssessRule> {}
}
