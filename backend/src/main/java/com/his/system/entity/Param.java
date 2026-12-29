package com.his.system.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_param")
public class Param {
    @TableId
    private String paramKey;
    private String paramValue;
    private String valueType;
    private String category;
    private String name;
    private String nameEn;
    private Long updatedBy;
    private LocalDateTime updatedAt;
}
