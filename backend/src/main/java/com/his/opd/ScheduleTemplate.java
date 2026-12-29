package com.his.opd;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalTime;

/** 周排班模板。doctorId 为空表示科室普通号。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("opd_schedule_template")
public class ScheduleTemplate extends BaseEntity {
    private Long deptId;
    private Long doctorId;
    /** 1 周一 … 7 周日 */
    private Integer weekday;
    /** AM / PM / EVE */
    private String period;
    private LocalTime startTime;
    private LocalTime endTime;
    private Integer slotMinutes;
    private Integer slotCapacity;
    private String clinicType;
    private String chargeItemCode;
    private Integer status;
    private String remark;
    private Long roomId;
}
