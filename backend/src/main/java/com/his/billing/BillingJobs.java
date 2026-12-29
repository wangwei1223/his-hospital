package com.his.billing;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 收费定时任务：取消超时未付款的单据、重试未完成的退款与开票。 */
@Slf4j
@Component
public class BillingJobs {
    private final SettlementService settlements;
    private final InvoiceService invoices;

    public BillingJobs(SettlementService settlements, InvoiceService invoices) { this.settlements = settlements; this.invoices = invoices; }

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void run() {
        try {
            int n = settlements.cancelExpired();
            if (n > 0) log.info("取消超时未付款单据 {} 张", n);
            settlements.retryPendingRefunds();
            invoices.retryPending();
        } catch (RuntimeException e) {
            log.warn("收费定时任务失败：{}", e.getMessage());
        }
    }
}
