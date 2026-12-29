package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.ext.payment.PaymentListener;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/** 支付平台异步通知：只处理本院收费产生的订单（联调演练等其他订单忽略）。 */
@Component
public class BillingPaymentListener implements PaymentListener {
    private final SettlementService settlements;
    private final BillingMappers.PaymentMapper payments;

    public BillingPaymentListener(@Lazy SettlementService settlements, BillingMappers.PaymentMapper payments) {
        this.settlements = settlements; this.payments = payments;
    }

    @Override
    public void onPaid(PaymentNotice n) {
        if (!"SUCCESS".equals(n.state()) || n.outTradeNo() == null) return;
        if (!payments.exists(new LambdaQueryWrapper<Payment>().eq(Payment::getOutTradeNo, n.outTradeNo()))) return;
        settlements.onMobilePaid(n.outTradeNo(), n.tradeNo(), n.channel(), n.amount(), n.paidAt());
    }
}
