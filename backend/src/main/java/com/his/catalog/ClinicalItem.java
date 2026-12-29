package com.his.catalog;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 诊疗项目：医生可开立的检验、检查、治疗、手术、护理等项目。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dict_clinical_item")
public class ClinicalItem extends CatalogEntity {
    private String category;
    /** CONSULT / LAB / EXAM / PATH / TREAT / SURGERY / ANES / NURSING / BED / CHECKUP */
    private String requestType;
    /** FIXED 固定执行科室 / ORDERING 开单科室执行 */
    private String execMode;
    private Long execDeptId;
    private String unit;
    private Integer qtyDecimals;
    private Integer forOutpatient;
    private Integer forEmergency;
    private Integer forInpatient;
    private Integer forCheckup;
    private String specimen;
    private String procedureCode;
    private String remark;
    /** 列表展示：收费组成的当前合计价格，任一组成无有效价格时为空（非表字段）。 */
    @TableField(exist = false)
    private BigDecimal currentPrice;
    @TableField(exist = false)
    private Integer chargeLines;
}
