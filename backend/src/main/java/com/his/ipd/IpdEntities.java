package com.his.ipd;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 住院模块实体。 */
public final class IpdEntities {
    private IpdEntities() {}

    /** 床位。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("ipd_bed")
    public static class Bed extends BaseEntity {
        public static final String FREE = "FREE", OCCUPIED = "OCCUPIED", DISABLED = "DISABLED";
        private Long wardId;
        private String bedNo;
        private String roomNo;
        private String chargeItemCode;
        private String genderLimit;
        private String status;
        private Long admissionId;
        private Integer sortNo;
        private String remark;
    }

    /** 入院证。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("ipd_admit_notice")
    public static class AdmitNotice extends BaseEntity {
        public static final String ISSUED = "ISSUED", ADMITTED = "ADMITTED", CANCELLED = "CANCELLED";
        private String noticeNo;
        private Long patientId;
        private Long visitId;
        private Long deptId;
        private Long wardId;
        private String diagCode;
        private String diagName;
        private String admitCondition;
        private BigDecimal suggestedDeposit;
        private Long doctorId;
        private String doctorName;
        private LocalDateTime issuedAt;
        private String status;
        private Long admissionId;
        private String cancelReason;
        private String remark;
    }

    /** 住院记录。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("ipd_admission")
    public static class Admission extends BaseEntity {
        public static final String REGISTERED = "REGISTERED", IN_WARD = "IN_WARD", TRANSFERRING = "TRANSFERRING", DISCHARGED = "DISCHARGED",
                SETTLED = "SETTLED", CANCELLED = "CANCELLED";
        private String admissionNo;
        private Long patientId;
        private Long noticeId;
        private String noNoticeReason;
        private Long deptId;
        private Long wardId;
        private Long bedId;
        private Long doctorId;
        private Long nurseId;
        private String admitSource;
        private String admitCondition;
        private String diagCode;
        private String diagName;
        private String status;
        private LocalDateTime admittedAt;
        private Long admittedBy;
        private LocalDateTime wardInAt;
        private LocalDateTime dischargedAt;
        private LocalDateTime settledAt;
        private LocalDateTime cancelledAt;
        private String cancelReason;
        private String settleType;
        private String insPsnNo;
        private String insInsutype;
        private String insMdtrtId;
        private String insCertType;
        private String insCertNoEnc;
        private String nursingLevel;   // 当前护理等级（诊疗项目编码，护士校对护理等级医嘱时更新）
        private String diet;           // 当前饮食（字典 DIET）
        private String illState;       // 当前病情（字典 ILL_STATE：CRITICAL 病危 / SERIOUS 病重；空 = 病情稳定），由病情医嘱更新
        private String remark;
        // 转科：护士校对转科医嘱后写入 transfer_*；办理转出后状态为 TRANSFERRING，接收后清空
        private Long transferOrderId;
        private Long transferDeptId;
        private Long transferWardId;
        private LocalDateTime transferOutAt;
        private Long transferFromWardId;
        private Long transferFromDeptId;
        private Long transferFromBedId;
        // 出院：护士校对出院医嘱后写入（待出院），出院核对通过后 DISCHARGED
        private Long dischargeOrderId;
        private LocalDateTime dischargePlanAt;
        private String dischargeWay;
        private Long dischargeBedId;
        private Long dischargeCheckedBy;
        private String dischargeCheckedName;
        private Long settlementId;
    }

    /** 床位占用记录。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("ipd_bed_stay")
    public static class BedStay extends BaseEntity {
        public static final String WARD_IN = "WARD_IN", CHANGE_BED = "CHANGE_BED", TRANSFER = "TRANSFER", RETURN = "RETURN";
        private Long admissionId;
        private Long deptId;
        private Long wardId;
        private Long bedId;
        private LocalDateTime startAt;
        private LocalDateTime endAt;
        private String reason;
    }

    /** 每日自动计费记录（床位费、护理费、诊查费各一条 / 天）。费用明细在收费模块，来源 DAY、来源单据 = 本记录 id。 */
    @Data @EqualsAndHashCode(callSuper = true) @TableName("ipd_day_charge")
    public static class DayCharge extends BaseEntity {
        public static final String BED = "BED", NURSING = "NURSING", CONSULT = "CONSULT";
        public static final String CHARGED = "CHARGED", REVERSED = "REVERSED";
        private Long admissionId;
        private Long patientId;
        private Long wardId;
        private java.time.LocalDate billDate;
        private String kind;
        /** CHARGE 收费项目（床位）/ ITEM 诊疗项目（护理等级、诊查，按对应的收费项目计） */
        private String itemType;
        private String itemCode;
        private Long bedId;
        private java.math.BigDecimal amount;
        private String status;
        private String reverseReason;
    }
}
