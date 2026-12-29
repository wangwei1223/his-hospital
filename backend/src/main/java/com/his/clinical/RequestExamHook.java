package com.his.clinical;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 检查检验申请与执行（由检查检验模块实现）：签发时建执行单、作废时撤销、查询执行与报告状态。
 * 治疗处置等其他申请类型不处理（handles 返回 false）。医生站不读检查检验模块的表。
 */
public interface RequestExamHook {
    record ItemInfo(Long itemId, String itemCode, String itemName, String itemNameEn) {}

    record RequestInfo(Long requestId, String reqNo, String requestType, String visitType, Long visitId, String visitNo, Long patientId,
                       Long deptId, Long doctorId, String doctorName, Long execDeptId, String specimen, String clinicalNote,
                       String diagnosisText, List<ItemInfo> items) {}

    /**
     * 执行状态：NEW 待缴费 / WAIT_COLLECT 待采集 / WAIT_EXAM 待检查 / COLLECTED 已采集 / RECEIVED 已签收·已检查 /
     * REPORTED 已出报告 / REVOKED 医技已撤销 / CANCELLED。unread：报告开单医生尚未查看。
     */
    record ExamStatus(Long orderId, String status, String barcode, String rejectReason, String revokeReason, LocalDateTime reportedAt,
                      boolean abnormal, boolean critical, boolean unread) {}

    boolean handles(String requestType);

    /** 签发（在开申请的事务内调用）。 */
    void submitted(RequestInfo r);

    /** 医生作废申请（未缴费时）。 */
    void cancelled(Long requestId);

    Map<Long, ExamStatus> status(Collection<Long> requestIds);

    // ------------------------------------------------------------------ 住院（requestId = 住院医嘱 id，visitType = IPD）

    /** 标本条码打印内容。 */
    record SpecimenLabel(Long requestId, Long orderId, String barcode, String specimen, String container, String reqNo, List<ItemInfo> items) {}

    /** 住院申请不需要缴费：检验直接待采集，检查待检查并在事务提交后发送 PACS。 */
    void released(Long requestId);

    /** 病区打印标本条码（首次打印时分配条码号）。 */
    List<SpecimenLabel> labels(Collection<Long> requestIds);

    /** 病区确认采集，事务提交后发送 LIS。 */
    void collect(Long requestId);

    /** 撤销住院申请（医嘱作废）。已采集 / 已检查 / 已出报告的不能撤销（抛出提示）；已发送的通知对方撤销。 */
    void revoke(Long requestId, String reason);
}
