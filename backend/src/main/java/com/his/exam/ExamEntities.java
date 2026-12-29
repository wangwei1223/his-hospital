package com.his.exam;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.Set;

/** 检查检验执行单、明细、报告、检验结果。 */
public final class ExamEntities {
    private ExamEntities() {}

    @Data @EqualsAndHashCode(callSuper = true) @TableName("exm_order")
    public static class ExamOrder extends BaseEntity {
        public static final String NEW = "NEW", WAIT_COLLECT = "WAIT_COLLECT", WAIT_EXAM = "WAIT_EXAM", COLLECTED = "COLLECTED",
                RECEIVED = "RECEIVED", REPORTED = "REPORTED", REVOKED = "REVOKED", CANCELLED = "CANCELLED";
        /** 已执行（标本已采集或检查已做）：不能直接退费，须医技先撤销执行。 */
        public static final Set<String> EXECUTED = Set.of(COLLECTED, RECEIVED, REPORTED);
        public static final String LIS = "LIS", PACS = "PACS";

        private Long requestId;
        private String reqNo;
        private String requestType;
        private String target;
        private String visitType;
        private Long visitId;
        private String visitNo;
        private Long patientId;
        private Long deptId;
        private Long doctorId;
        private String doctorName;
        private Long execDeptId;
        private String specimen;
        private String clinicalNote;
        private String diagnosisText;
        private String status;
        private String barcode;
        private LocalDateTime paidAt;
        private LocalDateTime collectedAt;
        private Long collectedBy;
        private String collectorName;
        private LocalDateTime sentAt;
        private String sendError;
        private LocalDateTime receivedAt;
        private LocalDateTime reportedAt;
        private String rejectReason;
        private LocalDateTime revokedAt;
        private String revokeReason;
        private String cancelReason;

        /** 检验与病理需要采集标本，检查直接到医技科室。 */
        public boolean needsSpecimen() { return LIS.equals(target); }
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("exm_order_item")
    public static class ExamOrderItem extends BaseEntity {
        public static final String ACTIVE = "ACTIVE", CANCELLED = "CANCELLED";
        private Long orderId;
        private Long requestItemId;
        private String itemCode;
        private String itemName;
        private String itemNameEn;
        private String status;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("exm_report")
    public static class ExamReport extends BaseEntity {
        private Long orderId;
        private String reportNo;
        private String reportKind;
        private String findings;
        private String impression;
        private String accessionNo;
        private Integer imageCount;
        private Integer abnormal;
        private Integer critical;
        private String reporter;
        private String verifier;
        private LocalDateTime reportedAt;
        private Integer revision;
        private Integer withdrawn;
        private LocalDateTime viewedAt;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("exm_result")
    public static class ExamResult extends BaseEntity {
        private Long reportId;
        private Long orderId;
        private Integer sortNo;
        private String itemCode;
        private String code;
        private String name;
        private String nameEn;
        private String value;
        private String unit;
        private String refRange;
        private String flag;
        private Integer critical;
    }

    /** 危急值（EXM-04）：报告含危急结果时生成，推送开单医生（住院患者同时通知病区护士），医生确认并记录处理措施；超时提醒科室主任。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("exm_critical")
    public static class ExamCritical extends BaseEntity {
        public static final String PENDING = "PENDING", HANDLED = "HANDLED", VOID = "VOID";
        private Long examOrderId;
        private Long reportId;
        private Integer reportRevision;
        private String reqNo;
        private Long patientId;
        private String visitType;
        private Long visitId;
        private Long deptId;
        private Long wardId;
        private Long doctorId;
        private String doctorName;
        private String items;
        private String itemsEn;
        private LocalDateTime reportedAt;
        private String status;
        private Long nurseReadBy;
        private String nurseReadName;
        private LocalDateTime nurseReadAt;
        private Long handledBy;
        private String handledName;
        private LocalDateTime handledAt;
        private String measure;
        private LocalDateTime escalatedAt;
    }
}
