package com.his.billing;

import java.util.List;

/**
 * 退费前的业务校验：已发药、已执行的检查等不能退费。由药房、医技等模块实现（第 5、6 步），
 * 不允许时抛 BizException 说明原因。申请退费和办理退款时都会调用。
 */
public interface ChargeRefundGuard {
    /** 处理哪类费用来源（Charge.sourceType），如 RX。 */
    String sourceType();

    void check(List<Charge> charges);
}
