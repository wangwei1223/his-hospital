package com.his.catalog;

import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 医疗字典公共字段：院内码（主键语义，不复用）、名称、英文名、拼音首码、启停状态。 */
@Data
@EqualsAndHashCode(callSuper = true)
public abstract class CatalogEntity extends BaseEntity {
    private String code;
    private String name;
    private String nameEn;
    private String pinyin;
    private Integer status;
}
