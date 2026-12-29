package com.his.patient;

import com.baomidou.mybatisplus.annotation.TableName;
import com.his.common.entity.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("pat_allergy")
public class Allergy extends BaseEntity {
    private Long patientId;
    /** DRUG / FOOD / OTHER */
    private String allergenType;
    private String allergenCode;
    private String allergenName;
    private String reaction;
    /** MILD / MODERATE / SEVERE */
    private String severity;
    /** SELF 患者自述 / RECORD 既往病历 / TEST 皮试或检测 */
    private String source;
}
