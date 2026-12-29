package com.his.opd;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 诊室。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("opd_room")
public class Room extends BaseEntity {
    private Long deptId;
    private String code;
    private String name;
    private String nameEn;
    private String location;
    private Integer sortNo;
    private Integer status;
}
