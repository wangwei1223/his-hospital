package com.his.billing;

/** 结算事件：在收费事务内发布，发票等在事务提交后处理（外部接口不能在事务内调用）。 */
public final class BillingEvents {
    private BillingEvents() {}

    /** 收费结算单已完成（已收齐）。 */
    public record SettlementCompleted(Long settlementId) {}

    /** 收费结算单已退费（全部或部分）。refundId 为退费结算单。 */
    public record SettlementRefunded(Long settlementId, Long refundId, String reason) {}
}
