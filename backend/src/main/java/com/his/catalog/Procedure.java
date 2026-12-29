package com.his.catalog;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 手术操作（ICD-9-CM-3）。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dict_procedure")
public class Procedure extends CatalogEntity {
    /** SURGERY / PROCEDURE / DIAGNOSTIC / INTERVENTION */
    private String opType;
    /** 手术分级 1~4 */
    private Integer opLevel;
    /** 展示用：默认外部编码（如 ICD-10），非表字段。 */
    @TableField(exist = false)
    private String externalCode;
    @TableField(exist = false)
    private String externalSystem;
}
