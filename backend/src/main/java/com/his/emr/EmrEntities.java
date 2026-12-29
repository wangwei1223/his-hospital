package com.his.emr;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;

/** 电子病历实体：模板、文书（当前版本）、文书版本（只增不改）。 */
public final class EmrEntities {
    private EmrEntities() {}

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_template")
    public static class EmrTemplate extends BaseEntity {
        private String docType;
        private String name;
        private String scope;
        private Long deptId;
        private Long ownerUserId;
        private String content;
        private Integer status;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_document")
    public static class EmrDocument extends BaseEntity {
        private Long patientId;
        /** 门诊就诊 ID（门诊病历） */
        private Long visitId;
        private String docType;
        private String title;
        private Long templateId;
        private String status;
        private Integer versionNo;
        private String content;
        private String structured;
        private String contentHash;
        private Long authorId;
        private String authorName;
        private Long submittedBy;
        private LocalDateTime submittedAt;
        /** 住院记录 ID（住院病历） */
        private Long admissionId;
        /** 书写时患者所在科室（住院病历 = 住院科室，审签按科室） */
        private Long deptId;
        /** 记录时间（病程记录按此排序，书写时限按此判断） */
        private LocalDateTime recordAt;
        private String authorTitle;
        private Long signerId;
        private String signerName;
        private String signerTitle;
        private LocalDateTime signedAt;
        /** 最近一次退回 / 解锁的意见或原因 */
        private String signComment;
        /** 最近一次回到草稿的方式：SIGN 上级医师退回 / QC 质控退回 / UNLOCK 解锁 */
        private String returnType;
        private String returnedByName;
        private LocalDateTime returnedAt;
        /** 首次提交时间（书写完成）：书写时限按此判断，解锁、退回后再提交不变 */
        private LocalDateTime firstSubmittedAt;
    }

    /** 已完成文书的解锁申请：书写医师申请 → 病案质控员审批 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_unlock_request")
    public static class EmrUnlockRequest extends BaseEntity {
        public static final String PENDING = "PENDING", APPROVED = "APPROVED", REJECTED = "REJECTED", CANCELLED = "CANCELLED";
        private Long documentId;
        private Long patientId;
        private Long admissionId;
        private Long deptId;
        private String docType;
        private String docTitle;
        private String reason;
        private String status;
        private Long requestedBy;
        private String requestedName;
        private Long handledBy;
        private String handledName;
        private LocalDateTime handledAt;
        private String handleComment;
    }

    /** 文书操作记录（状态变化） */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_doc_log")
    public static class EmrDocLog extends BaseEntity {
        private Long documentId;
        private String action;
        private Integer versionNo;
        private String statusAfter;
        private Long operatorId;
        private String operatorName;
        private String comment;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_document_version")
    public static class EmrDocumentVersion extends BaseEntity {
        private Long documentId;
        private Integer versionNo;
        private String changeType;
        private String content;
        private String structured;
        private String contentHash;
        private String editorName;
    }

    /** 质控规则：TIME 书写时限（锚点 + 小时数）/ FIELD 内容（数据元不能为空、长度上限） */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("emr_qc_rule")
    public static class EmrQcRule extends BaseEntity {
        public static final String TIME = "TIME", FIELD = "FIELD";
        private String code;
        private String kind;
        private String docType;
        private String anchor;
        private String illState;
        private Integer hours;
        private String conceptId;
        private Integer maxLen;
        private String name;
        private String nameEn;
        private String basis;
        private Integer enabled;
        private Integer sortNo;
    }

    @Mapper public interface TemplateMapper extends BaseMapper<EmrTemplate> {}
    @Mapper public interface DocumentMapper extends BaseMapper<EmrDocument> {}
    @Mapper public interface VersionMapper extends BaseMapper<EmrDocumentVersion> {}
    @Mapper public interface UnlockMapper extends BaseMapper<EmrUnlockRequest> {}
    @Mapper public interface DocLogMapper extends BaseMapper<EmrDocLog> {}
    @Mapper public interface QcRuleMapper extends BaseMapper<EmrQcRule> {}
}
