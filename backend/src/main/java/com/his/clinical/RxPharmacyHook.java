package com.his.clinical;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 处方与药房的衔接（由药房模块实现）：签发时校验并预占库存、作废时释放、查询审方与发药状态、开方时查可用库存。
 * 医生站不读药房的表。
 */
public interface RxPharmacyHook {
    record RxItemInfo(Long itemId, String drugCode, String drugName, String spec, BigDecimal qty, String unit) {}

    record RxInfo(Long rxId, String rxNo, String rxKind, Long patientId, Long visitId, Long deptId, Long doctorId, String doctorName,
                  List<RxItemInfo> items) {}

    /** 药房侧状态：审方 PENDING/APPROVED/REJECTED；调配 ACTIVE/DISPENSED/CLOSED。 */
    record PharmStatus(String reviewStatus, String reviewComment, String reviewerName, String status, String closeReason,
                       String dispensedName, LocalDateTime dispensedAt) {}

    /** 发药药房及各药品可用库存（最小单位）。 */
    record Availability(Long pharmacyId, String pharmacyName, String pharmacyNameEn, Map<String, BigDecimal> available) {}

    /** 签发：校验库存并预占，在签发事务内调用；库存不足抛 BizException。 */
    void submitted(RxInfo rx);

    /** 医生作废处方：释放预占。 */
    void cancelled(Long rxId);

    Map<Long, PharmStatus> status(Collection<Long> rxIds);

    Availability available(String rxKind, Collection<String> drugCodes);
}
