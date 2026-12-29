package com.his.dict;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("dict_item")
public class DictItem {
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private String typeCode;
    private String itemCode;
    private String name;
    private String nameEn;
    private String pinyin;
    private Integer sortNo;
    private Integer status;
    @TableField(fill = FieldFill.INSERT)
    private Long createdBy;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Long updatedBy;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
    @TableLogic
    private Integer deleted;
    @Version
    private Integer version;
}
