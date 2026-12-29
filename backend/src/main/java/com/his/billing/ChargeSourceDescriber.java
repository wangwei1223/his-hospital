package com.his.billing;

import java.util.Collection;
import java.util.Map;

/** 费用来源的显示名称（如"西药处方 CF0000000012"），由开单模块实现；收费处据此分组显示待缴费明细。 */
public interface ChargeSourceDescriber {
    String sourceType();

    /** 来源 ID → 显示信息。 */
    Map<Long, SourceInfo> describe(Collection<Long> sourceIds);

    /** @param kind 来源细类（如 WESTERN、HERBAL、LAB），前端按枚举显示；no 单据号；doctorName 开单医生 */
    record SourceInfo(String kind, String no, String doctorName) {}
}
