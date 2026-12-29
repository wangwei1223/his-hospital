package com.his.print;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 打印模板：版式 JSON（单位 mm），按单据类型选默认模板。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("print_template")
public class PrintTemplate extends BaseEntity {
    private String code;
    private String name;
    private String nameEn;
    private String bizType;
    private BigDecimal paperWidth;
    private BigDecimal paperHeight;
    private String content;
    private Integer isDefault;
    private Integer revision;
    private String remark;
    private Integer status;
}
