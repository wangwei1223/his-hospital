package com.his.patient;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/** 患者主索引（EMPI）。字段代码遵循 WS 445 / GB/T 值域。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("pat_patient")
public class Patient extends BaseEntity {
    private String patientNo;
    private String name;
    private String pinyin;
    private String genderCode;
    private LocalDate birthDate;
    private String idTypeCode;
    private String idNoEnc;
    private String idNoHash;
    private String phoneEnc;
    private String phoneHash;
    private String addressEnc;
    private String nationalityCode;
    private String ethnicityCode;
    private String maritalCode;
    private String occupationCode;
    private String bloodAboCode;
    private String contactName;
    private String contactRelation;
    private String contactPhoneEnc;
    private String insuranceType;
    private String insuranceNo;
    private Integer allergyFlag;
    /** UNKNOWN 未询问 / NONE 无已知过敏 / HAS 有过敏 */
    private String allergyStatus;
    private Integer temporary;
    private Long mergedIntoId;
    private Integer status;
}
