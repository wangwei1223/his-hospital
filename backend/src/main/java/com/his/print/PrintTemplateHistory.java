package com.his.print;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 版式历史版本。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("print_template_history")
public class PrintTemplateHistory extends BaseEntity {
    private Long templateId;
    private Integer revision;
    private BigDecimal paperWidth;
    private BigDecimal paperHeight;
    private String content;
}
