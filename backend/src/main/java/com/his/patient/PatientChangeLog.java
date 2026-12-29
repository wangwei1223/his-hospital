package com.his.patient;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("pat_change_log")
public class PatientChangeLog {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long orgId;
    private Long patientId;
    private String changeType;
    private String fieldName;
    private String oldValue;
    private String newValue;
    private String reason;
    private Long createdBy;
    private LocalDateTime createdAt;
    /** 修改人姓名（查询时填充，不落库）。 */
    @TableField(exist = false)
    private String createdByName;
}
