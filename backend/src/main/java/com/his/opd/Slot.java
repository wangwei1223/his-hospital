package com.his.opd;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalTime;

/** 号源时段。used 含预约和挂号占用。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("opd_slot")
public class Slot extends BaseEntity {
    private Long scheduleId;
    private Integer seqNo;
    private LocalTime startTime;
    private LocalTime endTime;
    private Integer capacity;
    private Integer used;
    private Integer noStart;
}
