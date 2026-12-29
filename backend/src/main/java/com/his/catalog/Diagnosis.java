package com.his.catalog;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 诊断（院内码）。病历中保存诊断时须同时保存外部编码、版本与名称快照。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dict_diagnosis")
public class Diagnosis extends CatalogEntity {
    /** WESTERN / TCM_DISEASE / TCM_SYNDROME */
    private String category;
    private String specialty;
    /** 展示用：默认外部编码（如 ICD-10），非表字段。 */
    @TableField(exist = false)
    private String externalCode;
    @TableField(exist = false)
    private String externalSystem;
}
