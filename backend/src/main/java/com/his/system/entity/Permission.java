package com.his.system.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("sys_permission")
public class Permission {
    private Long id;
    private String code;
    private String name;
    private String nameEn;
    private String permType;
    private String parentCode;
    private String path;
    private String icon;
    private Integer sortNo;
    private String grantKind;
}
