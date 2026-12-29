package com.his.catalog;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 给药/执行频次。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dict_frequency")
public class Frequency extends CatalogEntity {
    private Integer times;
    private Integer periodDays;
    private String execTimes;
    private Integer sortNo;
}
