package com.his.patient;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/** 个人史、婚育史、月经史及各类病史的"否认"，每位患者一条。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("pat_health_profile")
public class HealthProfile extends BaseEntity {
    private Long patientId;
    /** 经询问否认的病史类别，逗号分隔 */
    private String denied;
    private String smoking;
    private String smokingDetail;
    private String drinking;
    private String drinkingDetail;
    private String personalNote;
    private Integer pregnancies;
    private Integer births;
    private String obstetricNote;
    private Integer menarcheAge;
    private String cycleDays;
    private String periodDays;
    private LocalDate lmp;
    private Integer menopause;
    private Integer menopauseAge;
    private String menstrualNote;
}
