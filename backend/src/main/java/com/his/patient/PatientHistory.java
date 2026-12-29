package com.his.patient;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 病史条目：既往疾病、手术、外伤、输血、家族史、传染病、预防接种。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("pat_history")
public class PatientHistory extends BaseEntity {
    private Long patientId;
    private String category;
    private String itemCode;
    private String itemName;
    private String relation;
    /** YYYY、YYYY-MM 或 YYYY-MM-DD */
    private String occurTime;
    private Integer chronic;
    private String detail;
    /** 展示用：关联字典的标准编码（疾病 ICD-10、手术 ICD-9-CM-3），非表字段。 */
    @TableField(exist = false)
    private String stdCode;
}
