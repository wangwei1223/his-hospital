package com.his.catalog;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 药品。计价单位为最小单位，包装单位按 packQty 换算（拆零）。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dict_drug")
public class Drug extends CatalogEntity {
    private String tradeName;
    /** WESTERN / PATENT / HERB_PIECE / HERB_GRANULE */
    private String drugCategory;
    private String dosageForm;
    private String spec;
    private String manufacturer;
    private String approvalNo;
    private String packUnit;
    private BigDecimal packQty;
    private String unit;
    private BigDecimal dosePerUnit;
    private String doseUnit;
    private Integer priceDecimals;
    private Integer qtyDecimals;
    private String defaultRoute;
    private String defaultFrequency;
    private BigDecimal defaultDose;
    private BigDecimal maxSingleDose;
    private BigDecimal maxDailyDose;
    /** NONE / UNRESTRICTED / RESTRICTED / SPECIAL */
    private String antibacterialLevel;
    private Integer otc;
    private Integer highAlert;
    private Integer skinTest;
    private String insuranceClass;
    private String remark;
    /** 主要成分（规则按成分匹配）；中药饮片填药材名 */
    private String ingredient;
    /** 药理分类（同类重复、按类过敏/配伍） */
    private String drugClass;
    private BigDecimal pedMaxDosePerKg;
    private BigDecimal pedMaxDailyPerKg;
    /** 中药默认特殊煎法（DECOCT_METHOD） */
    private String decoctMethod;
    /** 列表展示：当前有效价格（非表字段）。 */
    @TableField(exist = false)
    private BigDecimal currentPrice;
}
