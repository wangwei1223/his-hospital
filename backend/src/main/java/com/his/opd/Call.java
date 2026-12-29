package com.his.opd;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 叫号记录（叫号屏数据源，姓名已脱敏）。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("opd_call")
public class Call extends BaseEntity {
    public static final String CALL = "CALL", RECALL = "RECALL";

    private Long visitId;
    private Long scheduleId;
    private Long deptId;
    private Long roomId;
    private String roomName;
    private String roomNameEn;
    private Integer queueNo;
    private String nameMasked;
    private String kind;
    private LocalDateTime calledAt;
    private Long calledBy;
}
