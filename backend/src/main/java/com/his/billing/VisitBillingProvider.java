package com.his.billing;

/**
 * 就诊信息（由门诊模块实现）：收费处显示就诊号、科室、医生；医保就诊返回医保挂号信息（门诊收费沿用挂号时的 2201 就诊 ID）。
 * 计费模块不直接读门诊表。
 */
public interface VisitBillingProvider {
    /** @param settleType SELF / INSURANCE；ins 仅医保就诊有值 */
    record VisitInfo(Long visitId, Long patientId, String visitNo, java.time.LocalDate visitDate, Long deptId, String deptName,
                     String deptNameEn, Long doctorId, String doctorName, String doctorNameEn, String settleType,
                     SettlementService.InsContext ins) {}

    VisitInfo info(Long visitId);

    /** 诊间结算：当前医生能否为这次就诊收费（不能时抛 403）。 */
    void checkPointOfCare(Long visitId);
}
