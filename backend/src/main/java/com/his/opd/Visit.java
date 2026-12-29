package com.his.opd;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/** 门诊就诊（预约 / 挂号）。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("opd_visit")
public class Visit extends BaseEntity {
    public static final String BOOKED = "BOOKED", PAYING = "PAYING", REGISTERED = "REGISTERED", CANCELLED = "CANCELLED", NO_SHOW = "NO_SHOW";
    /** 分诊：候诊（已签到）、已叫号、过号。 */
    public static final String WAITING = "WAITING", CALLED = "CALLED", MISSED = "MISSED";
    /** 医生站：IN_PROGRESS 就诊中 / FINISHED 已诊 */
    public static final String IN_PROGRESS = "IN_PROGRESS", FINISHED = "FINISHED";

    private String visitNo;
    private Long patientId;
    private Long deptId;
    private Long doctorId;
    private Long scheduleId;
    private Long slotId;
    private LocalDate visitDate;
    private LocalTime slotStart;
    private LocalTime slotEnd;
    private Integer queueNo;
    private String clinicType;
    private String chargeItemCode;
    private String status;
    private String source;
    private Integer booked;
    private LocalDateTime bookedAt;
    private Long bookedBy;
    private LocalDateTime registeredAt;
    private Long registeredBy;
    private LocalDateTime cancelledAt;
    private Long cancelledBy;
    private String cancelReason;
    private String settleType;
    private Long settlementId;
    private String insPsnNo;
    private String insInsutype;
    private String insMdtrtId;
    private String insCertType;
    private String insCertNoEnc;
    private String remark;
    private LocalDateTime checkedInAt;
    private Long checkedInBy;
    private Long sortKey;
    private Integer priority;
    private LocalDateTime calledAt;
    private Integer callCount;
    private LocalDateTime missedAt;
    private LocalDateTime seenAt;
    private Long seenBy;
    private LocalDateTime finishedAt;
    private Long finishedBy;
}
