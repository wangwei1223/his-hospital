package com.his.dict;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("dict_type")
public class DictType {
    @TableId
    private String typeCode;
    private String name;
    private String nameEn;
    private String standardRef;
    /** 0 = 国家标准值域，不能增删代码，只能修改英文名和排序 */
    private Integer editable;
    private Integer sortNo;
}
