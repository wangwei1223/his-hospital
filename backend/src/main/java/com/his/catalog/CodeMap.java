package com.his.catalog;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import com.his.common.entity.BaseEntity;
import java.time.LocalDate;

/** 院内码与外部编码（国标、ICD 各版本、医保）的映射，带生效/失效日期。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dict_code_map")
public class CodeMap extends BaseEntity {
    private String entityType;
    private String internalCode;
    private String codeSystem;
    private String codeVersion;
    private String externalCode;
    private String externalName;
    /** EQUIVALENT / BROADER / NARROWER / NAME_CHANGED */
    private String relation;
    private Integer needsReview;
    private Integer isDefault;
    private LocalDate effectiveFrom;
    /** 不含当日；空表示持续有效 */
    private LocalDate effectiveTo;
    private String remark;
    private Integer status;
}
