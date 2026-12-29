package com.his.exam;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.billing.BillingEvents;
import com.his.billing.ChargeService;
import com.his.exam.ExamEntities.ExamOrder;
import com.his.exam.ExamEntities.ExamOrderItem;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 与收费同步：缴费后检验进入待采集、检查进入待检查并发送 PACS；退费后撤销对应项目（全部退完则撤销申请并通知对方）。
 * 定时任务兜底：补处理漏掉的缴费 / 作废，重发未送达的申请。
 */
@Slf4j
@Component
public class ExamSync {
    private final ExamOrders o;
    private final ExamDispatcher dispatcher;
    private final ChargeService charges;
    private final TransactionTemplate tx;

    public ExamSync(ExamOrders o, ExamDispatcher dispatcher, ChargeService charges, PlatformTransactionManager tm) {
        this.o = o; this.dispatcher = dispatcher; this.charges = charges; this.tx = new TransactionTemplate(tm);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCompleted(BillingEvents.SettlementCompleted e) {
        try {
            List<Long> ids = charges.paidBy(e.settlementId()).stream().map(ChargeService.ChargeInfo::sourceId).filter(Objects::nonNull).distinct().toList();
            for (ExamOrder x : o.byRequests(ids)) if (ExamOrder.NEW.equals(x.getStatus())) advance(x.getId());
        } catch (RuntimeException ex) {
            log.warn("缴费后处理检查检验申请失败 settlementId={}：{}", e.settlementId(), ex.getMessage());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRefunded(BillingEvents.SettlementRefunded e) {
        try {
            Map<Long, List<ChargeService.ChargeInfo>> by = charges.refundedBy(e.refundId()).stream().filter(c -> c.sourceId() != null)
                    .collect(Collectors.groupingBy(ChargeService.ChargeInfo::sourceId));
            for (ExamOrder x : o.byRequests(by.keySet())) refunded(x.getId(), by.get(x.getRequestId()));
        } catch (RuntimeException ex) {
            log.warn("退费后撤销检查检验申请失败 refundId={}：{}", e.refundId(), ex.getMessage());
        }
    }

    /** 待缴费 → 已缴费：检验待采集，检查待检查并立即发送。 */
    void advance(Long orderId) {
        Boolean send = tx.execute(s -> {
            ExamOrder x = o.require(orderId);
            if (!ExamOrder.NEW.equals(x.getStatus())) return false;
            String pay = payState(x);
            if ("CANCELLED".equals(pay)) {
                x.setStatus(ExamOrder.CANCELLED);
                x.setCancelReason("DOCTOR");
                o.save(x);
                return false;
            }
            if (!"PAID".equals(pay)) return false;
            x.setPaidAt(LocalDateTime.now());
            x.setStatus(x.needsSpecimen() ? ExamOrder.WAIT_COLLECT : ExamOrder.WAIT_EXAM);
            o.save(x);
            return ExamOrder.WAIT_EXAM.equals(x.getStatus());
        });
        if (Boolean.TRUE.equals(send)) dispatcher.send(orderId);
    }

    private void refunded(Long orderId, List<ChargeService.ChargeInfo> list) {
        String[] post = {null};   // CANCEL 通知对方撤销 / RESEND 按剩余项目重发
        ExamOrder[] snap = {null};
        tx.executeWithoutResult(s -> {
            ExamOrder x = o.require(orderId);
            if (ExamOrder.CANCELLED.equals(x.getStatus())) return;
            boolean all = list.stream().anyMatch(c -> c.sourceItemId() == null);
            Set<Long> itemIds = list.stream().map(ChargeService.ChargeInfo::sourceItemId).filter(Objects::nonNull).collect(Collectors.toSet());
            for (ExamOrderItem it : o.activeItems(orderId)) {
                if (all || itemIds.contains(it.getRequestItemId())) {
                    it.setStatus(ExamOrderItem.CANCELLED);
                    o.items.updateById(it);
                }
            }
            boolean sent = x.getSentAt() != null && !ExamOrder.REVOKED.equals(x.getStatus());
            if (o.activeItems(orderId).isEmpty() || "REFUNDED".equals(payState(x))) {
                x.setStatus(ExamOrder.CANCELLED);
                x.setCancelReason("REFUNDED");
                if (sent) post[0] = "CANCEL";
            } else if (sent && ExamOrder.WAIT_EXAM.equals(x.getStatus())) {
                x.setSentAt(null);
                post[0] = "RESEND";
            }
            o.save(x);
            snap[0] = x;
        });
        if ("CANCEL".equals(post[0])) dispatcher.cancelRemote(snap[0], "退费");
        else if ("RESEND".equals(post[0])) dispatcher.send(orderId);
    }

    private String payState(ExamOrder x) {
        ChargeService.SourceStatus st = charges.status(ChargeService.SOURCE_REQ, List.of(x.getRequestId())).get(x.getRequestId());
        return st == null ? null : st.status();
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void run() {
        try {
            for (ExamOrder x : o.orders.selectList(new LambdaQueryWrapper<ExamOrder>().eq(ExamOrder::getStatus, ExamOrder.NEW).last("LIMIT 200")))
                advance(x.getId());
            for (ExamOrder x : o.orders.selectList(new LambdaQueryWrapper<ExamOrder>()
                    .in(ExamOrder::getStatus, ExamOrder.WAIT_EXAM, ExamOrder.COLLECTED).isNull(ExamOrder::getSentAt).last("LIMIT 100")))
                dispatcher.send(x.getId());
        } catch (RuntimeException e) {
            log.warn("检查检验定时任务失败：{}", e.getMessage());
        }
    }
}
