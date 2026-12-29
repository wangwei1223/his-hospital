package com.his.org;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("org_institution")
public class Institution {
    @TableId(type = IdType.INPUT)
    private Long id;
    private String code;
    private String name;
    private String nameEn;
    private String shortName;
    private String grade;
    private String hospType;
    private String ownership;
    private String address;
    private String phone;
    private Integer status;
    private Long updatedBy;
    private LocalDateTime updatedAt;
    @TableLogic
    private Integer deleted;
    @Version
    private Integer version;
}
