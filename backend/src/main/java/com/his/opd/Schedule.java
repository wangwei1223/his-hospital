package com.his.opd;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalTime;

/** 出诊排班。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("opd_schedule")
public class Schedule extends BaseEntity {
    public static final String OPEN = "OPEN", STOPPED = "STOPPED";

    private Long deptId;
    private Long doctorId;
    private LocalDate workDate;
    private String period;
    private LocalTime startTime;
    private LocalTime endTime;
    private Integer slotMinutes;
    private Integer slotCapacity;
    private String clinicType;
    private String chargeItemCode;
    private String status;
    private String stopReason;
    private Long templateId;
    private Long roomId;
}
