package com.his.org;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("org_staff")
public class Staff extends BaseEntity {
    private String code;
    private String name;
    private String nameEn;
    private String pinyin;
    private String genderCode;
    private LocalDate birthDate;
    private Long deptId;
    /** DOCTOR / NURSE / PHARMACIST / TECHNICIAN / CASHIER / ADMIN / OTHER */
    private String staffType;
    private String titleCode;
    private String licenseNo;
    private LocalDate licenseExpiry;
    private String idNoEnc;
    private String idNoHash;
    private String phoneEnc;
    private LocalDate entryDate;
    private Integer status;
    /** 抗菌药物处方权：为空按职称默认（参数 rx.abxLevelByTitle） */
    private String abxLevel;
}
