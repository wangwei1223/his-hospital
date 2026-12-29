package com.his.ipd;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 护理等级历史（来自住院医嘱，由医嘱模块实现）。住院模块按每天 0 点的护理等级计护理费。
 */
public interface CareLevelProvider {

    /** 一段护理等级：itemCode 为诊疗项目编码；to 为空表示仍在执行。 */
    record CareLevel(Long admissionId, String itemCode, LocalDateTime from, LocalDateTime to) {}

    /** 已经护士校对生效的护理等级医嘱（按开始时间）。 */
    List<CareLevel> levels(Collection<Long> admissionIds);

    /** 已经护士校对生效的病情医嘱（itemCode = ILL_STATE：CRITICAL 病危 / SERIOUS 病重），按开始时间。 */
    List<CareLevel> conditions(Collection<Long> admissionIds);
}
