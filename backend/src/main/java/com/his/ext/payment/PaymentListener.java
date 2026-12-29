package com.his.ext.payment;

/**
 * 支付结果通知的业务处理（1B 的收费模块实现）。必须幂等：同一订单可能收到多次通知。
 * 抛异常表示处理失败，支付平台会稍后重发。
 */
public interface PaymentListener {
    void onPaid(PaymentNotice notice);

    record PaymentNotice(String outTradeNo, String tradeNo, String state, String channel, java.math.BigDecimal amount,
                         java.time.LocalDateTime paidAt) {}
}
