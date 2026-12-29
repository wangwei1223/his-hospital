package com.his.clinical;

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
import java.util.Set;

/** 住院医嘱（IPD-04/05）：医嘱、中药明细、操作记录。 */
public final class IpOrderEntities {
    private IpOrderEntities() {}

    @Data @EqualsAndHashCode(callSuper = true) @TableName("cln_ip_order")
    public static class IpOrder extends BaseEntity {
        public static final String LONG = "LONG", TEMP = "TEMP";
        public static final String DRUG = "DRUG", HERBAL = "HERBAL", TREAT = "TREAT", NURSING = "NURSING", DIET = "DIET",
                CONDITION = "CONDITION", EXAM = "EXAM", TEXT = "TEXT", TRANSFER = "TRANSFER", DISCHARGE = "DISCHARGE";
        public static final Set<String> CATEGORIES = Set.of(DRUG, HERBAL, TREAT, NURSING, DIET, CONDITION, EXAM, TEXT, TRANSFER, DISCHARGE);
        /** 床位卡标记类医嘱（护理等级、饮食、病情）：长期医嘱，同类新医嘱生效时自动停止原来的 */
        public static final Set<String> CARE_FLAGS = Set.of(NURSING, DIET, CONDITION);
        /** 出入转医嘱（转科、出院）：临时医嘱，不拆执行记录，由护士办理转出 / 出院核对后完成。 */
        public static final Set<String> ADT = Set.of(TRANSFER, DISCHARGE);
        public static final String DRAFT = "DRAFT", SUBMITTED = "SUBMITTED", VERIFIED = "VERIFIED", COMPLETED = "COMPLETED",
                REJECTED = "REJECTED", STOP_PENDING = "STOP_PENDING", STOPPED = "STOPPED", CANCELLED = "CANCELLED";
        /** 仍然有效（会生成执行单 / 占用"当前护理等级"等）的状态。 */
        public static final Set<String> LIVE = Set.of(SUBMITTED, VERIFIED, STOP_PENDING);
        public static final String PHARM_PENDING = "PENDING", PHARM_APPROVED = "APPROVED", PHARM_REJECTED = "REJECTED";
        public static final String SRC_NURSE = "NURSE", SRC_PHARM = "PHARM";

        private String orderNo;
        private Long admissionId;
        private Long patientId;
        private Long deptId;
        private Long wardId;
        private String orderType;
        private String category;
        private Long groupId;
        private Integer sortNo;
        private String itemCode;
        private String itemName;
        private String spec;
        private BigDecimal dose;
        private String doseUnit;
        private String route;
        private String frequency;
        private BigDecimal qty;
        private String unit;
        private Integer days;
        private String herbForm;
        private Integer herbDoses;
        private String decoction;
        private String herbFrequency;
        private String herbUsage;
        private Integer skinTest;
        private Long execDeptId;
        private String clinicalNote;
        private LocalDateTime startAt;
        private LocalDateTime stopAt;
        private String status;
        private String pharmStatus;
        private Integer pharmPost;
        private Long pharmBy;
        private String pharmName;
        private LocalDateTime pharmAt;
        private String pharmComment;
        private Long doctorId;
        private String doctorName;
        private LocalDateTime submittedAt;
        private Long verifiedBy;
        private String verifiedName;
        private LocalDateTime verifiedAt;
        private Long rejectedBy;
        private String rejectedName;
        private LocalDateTime rejectedAt;
        private String rejectSource;
        private String rejectReason;
        private Long stopBy;
        private String stopName;
        private LocalDateTime stopRequestedAt;
        private String stopReason;
        private Long stopVerifiedBy;
        private String stopVerifiedName;
        private LocalDateTime stopVerifiedAt;
        private Long cancelBy;
        private String cancelName;
        private LocalDateTime cancelledAt;
        private String cancelReason;
        private String alerts;
        private Integer revision;
        private String remark;
        private Long targetDeptId;     // 转科医嘱：转入科室
        private Long targetWardId;     // 转科医嘱：转入病区
        private String dischargeWay;   // 出院医嘱：离院方式（字典 DISCHARGE_WAY）

        public boolean drug() { return DRUG.equals(category) || HERBAL.equals(category); }
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("cln_ip_order_herb")
    public static class IpOrderHerb extends BaseEntity {
        private Long orderId;
        private Integer sortNo;
        private String drugCode;
        private String drugName;
        private String spec;
        private BigDecimal dose;
        private String unit;
        private BigDecimal qty;
        private String decoctMethod;
        private String remark;
    }

    @Data @EqualsAndHashCode(callSuper = true) @TableName("cln_ip_order_log")
    public static class IpOrderLog extends BaseEntity {
        private Long orderId;
        private String action;
        private Long operatorId;
        private String operatorName;
        private String comment;
    }

    /** 医嘱执行记录（IPD-06）：长期医嘱按频次每天拆分，临时医嘱一条。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("cln_ip_exec")
    public static class IpExec extends BaseEntity {
        public static final String PENDING = "PENDING", DONE = "DONE", SKIPPED = "SKIPPED", CANCELLED = "CANCELLED";
        public static final String IV = "IV", INJ = "INJ", ORAL = "ORAL", DRUG = "DRUG", TREAT = "TREAT", LAB = "LAB", TEXT = "TEXT";
        /** 必须扫腕带 + 瓶贴执行的类型。 */
        public static final Set<String> SCAN = Set.of(IV, INJ);

        private Long orderId;
        private Long admissionId;
        private Long patientId;
        private Long wardId;
        private Long groupId;
        private String execType;
        private LocalDateTime planAt;
        private BigDecimal qty;
        private String barcode;
        private Integer labelPrinted;
        private String status;
        private Long execBy;
        private String execName;
        private LocalDateTime execAt;
        private Integer scanned;
        private String manualReason;
        private String skipReason;
        private String cancelReason;
        private String undoReason;
        private Integer charged;
        private String remark;

        public boolean scanRequired() { return SCAN.contains(execType); }
    }

    @Mapper public interface IpExecMapper extends BaseMapper<IpExec> {
        @Update("UPDATE cln_ip_exec SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }

    @Mapper public interface IpOrderMapper extends BaseMapper<IpOrder> {
        @Update("UPDATE cln_ip_order SET patient_id = #{keep}, updated_at = CURRENT_TIMESTAMP WHERE patient_id = #{merged}")
        int movePatient(@Param("keep") Long keep, @Param("merged") Long merged);
    }
    @Mapper public interface IpOrderHerbMapper extends BaseMapper<IpOrderHerb> {}
    @Mapper public interface IpOrderLogMapper extends BaseMapper<IpOrderLog> {}
}
