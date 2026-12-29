package com.his.billing;

/**
 * 结算结果回调：挂号、门诊收费等业务在结算完成、取消、退费时更新自己的数据。
 * 回调在收费事务内执行；实现类不要注入 SettlementService（避免循环依赖）。
 */
public interface SettlementListener {
    /** 处理哪类业务（Settlement.bizType），如 REGISTER。 */
    String bizType();

    void onSettled(Settlement s);

    /** 待缴费的结算单被取消（未收钱）。 */
    void onCancelled(Settlement s);

    /** 已结算的单据全额退费。 */
    void onRefunded(Settlement original, Settlement refund);
}
