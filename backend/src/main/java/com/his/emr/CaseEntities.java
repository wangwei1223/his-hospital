package com.his.emr;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 终末质控与病案归档：评分标准、病案（每次住院一条）、扣分与整改记录、操作记录、调阅记录。 */
public final class CaseEntities {
    private CaseEntities() {}

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_score_item")
    public static class ScoreItem extends BaseEntity {
        private String code;
        private String category;
        private String content;
        private String contentEn;
        private BigDecimal points;
        private BigDecimal maxPoints;
        private Integer veto;
        private String autoKey;
        private String docType;
        private Integer builtin;
        private Integer enabled;
        private Integer sortNo;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_case")
    public static class EmrCase extends BaseEntity {
        private Long admissionId;
        private Long patientId;
        private Long deptId;
        private LocalDateTime dischargedAt;
        private String status;
        private Integer reviewRound;
        private BigDecimal score;
        private String grade;
        private BigDecimal firstScore;
        private String firstGrade;
        private Integer returnCount;
        private String remark;
        private Long reviewerId;
        private String reviewerName;
        private LocalDateTime reviewedAt;
        private LocalDateTime passedAt;
        private LocalDateTime archivedAt;
        private Long archivedBy;
        private String archivedName;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_case_defect")
    public static class CaseDefect extends BaseEntity {
        private Long caseId;
        private Long admissionId;
        private Integer reviewRound;
        private Long itemId;
        private String itemCode;
        private String category;
        private String content;
        private BigDecimal points;
        private BigDecimal maxPoints;
        private Integer veto;
        private Integer qty;
        private String source;
        private String sourceKey;
        private Long documentId;
        private String docType;
        private String docTitle;
        private String note;
        private String fixStatus;
        private Long responsibleId;
        private String responsibleName;
        private String fixedNote;
        private String fixedName;
        private LocalDateTime fixedAt;
        private String verifiedName;
        private LocalDateTime verifiedAt;
        private String verifyComment;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_case_log")
    public static class CaseLog extends BaseEntity {
        private Long caseId;
        private String action;
        private String statusAfter;
        private Integer reviewRound;
        private String operatorName;
        private String comment;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_archive_access")
    public static class ArchiveAccess extends BaseEntity {
        private Long caseId;
        private Long admissionId;
        private Long patientId;
        private Long userId;
        private String userName;
        private String purpose;
        private String remark;
    }

    @Mapper public interface ScoreItemMapper extends BaseMapper<ScoreItem> {}
    @Mapper public interface CaseMapper extends BaseMapper<EmrCase> {}
    @Mapper public interface CaseDefectMapper extends BaseMapper<CaseDefect> {}
    @Mapper public interface CaseLogMapper extends BaseMapper<CaseLog> {}
    @Mapper public interface ArchiveAccessMapper extends BaseMapper<ArchiveAccess> {}
}
