package com.his.org;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("org_dept")
public class Dept extends BaseEntity {
    private String code;
    private String name;
    private String nameEn;
    private String pinyin;
    /** CLINICAL / MEDTECH / ADMIN / LOGISTICS */
    private String deptCategory;
    /** DEPT / WARD / PHARMACY / WAREHOUSE / CASHIER / EXEC */
    private String unitType;
    private Long parentId;
    private Integer outpatient;
    private Integer inpatient;
    private String location;
    private String phone;
    private Integer sortNo;
    private Integer status;
    /** 科室主任（人员 ID）：危急值超时未处理时提醒。 */
    private Long directorId;
}
