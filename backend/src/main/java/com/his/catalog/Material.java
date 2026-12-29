package com.his.catalog;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 医用耗材。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dict_material")
public class Material extends CatalogEntity {
    private String spec;
    private String manufacturer;
    private String registrationNo;
    private String packUnit;
    private BigDecimal packQty;
    private String unit;
    private Integer priceDecimals;
    private Integer qtyDecimals;
    private Integer billable;
    private String insuranceClass;
    private String remark;
    /** 列表展示：当前有效价格（非表字段）。 */
    @TableField(exist = false)
    private BigDecimal currentPrice;
}
