package com.his.catalog;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import com.his.common.entity.BaseEntity;
import java.math.BigDecimal;

/** 诊疗项目的收费组成。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dict_clinical_item_charge")
public class ClinicalItemCharge extends BaseEntity {
    private String itemCode;
    /** CHARGE / MATERIAL */
    private String chargeType;
    private String chargeCode;
    private BigDecimal qty;
    private Integer sortNo;
}
