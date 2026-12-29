package com.his.catalog;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 收费项目：计价单元，挂价格，按发票项目归类。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dict_charge_item")
public class ChargeItem extends CatalogEntity {
    private String unit;
    private String feeCategory;
    private String insuranceClass;
    private Integer priceDecimals;
    private Integer qtyDecimals;
    private String remark;
    /** 列表展示：当前有效价格（非表字段）。 */
    @TableField(exist = false)
    private BigDecimal currentPrice;
}
