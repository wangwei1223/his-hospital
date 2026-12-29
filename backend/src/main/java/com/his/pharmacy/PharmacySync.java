package com.his.pharmacy;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.billing.BillingEvents;
import com.his.billing.ChargeService;
import com.his.pharmacy.PharmacyEntities.RxTask;
import com.his.pharmacy.PharmacyEntities.RxTaskItem;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

/**
 * 与收费同步：退费后释放未发药品的预占；定时把过期未缴费的处方释放并作废费用，并对账（费用已退 / 已作废但仍预占的释放）。
 */
@Slf4j
@Component
public class PharmacySync {
    private final PharmacyTasks t;
    private final ChargeService charges;
    private final TransactionTemplate tx;

    public PharmacySync(PharmacyTasks t, ChargeService charges, PlatformTransactionManager tm) {
        this.t = t; this.charges = charges; this.tx = new TransactionTemplate(tm);
    }

    /** 收费事务提交后处理，失败不影响退费（定时对账兜底）。 */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRefunded(BillingEvents.SettlementRefunded e) {
        try {
            List<Long> itemIds = charges.refundedBy(e.refundId()).stream().map(ChargeService.ChargeInfo::sourceItemId).filter(Objects::nonNull).toList();
            if (itemIds.isEmpty()) return;
            tx.executeWithoutResult(s -> {
                List<RxTaskItem> list = t.items.selectList(new LambdaQueryWrapper<RxTaskItem>().in(RxTaskItem::getRxItemId, itemIds)
                        .eq(RxTaskItem::getStatus, RxTaskItem.RESERVED));
                if (list.isEmpty()) return;
                t.release(list);
                list.stream().map(RxTaskItem::getTaskId).distinct().forEach(id -> t.refresh(id, RxTask.CLOSE_REFUNDED));
            });
        } catch (RuntimeException ex) {
            log.warn("退费后释放药品预占失败 refundId={}：{}", e.refundId(), ex.getMessage());
        }
    }

    @Scheduled(initialDelay = 90_000, fixedDelay = 600_000)
    public void run() {
        try {
            int n = reconcile();
            if (n > 0) log.info("药房释放预占 {} 条", n);
        } catch (RuntimeException e) {
            log.warn("药房定时任务失败：{}", e.getMessage());
        }
    }

    /** 逐张处理待发药处方，返回释放的明细数。 */
    public int reconcile() {
        int total = 0;
        for (RxTask task : t.tasks.selectList(new LambdaQueryWrapper<RxTask>().eq(RxTask::getStatus, RxTask.ACTIVE))) {
            try {
                Integer n = tx.execute(s -> one(task.getId()));
                total += n == null ? 0 : n;
            } catch (RuntimeException e) {
                log.warn("处方 {} 对账失败：{}", task.getRxNo(), e.getMessage());
            }
        }
        return total;
    }

    private int one(Long taskId) {
        RxTask task = t.tasks.selectById(taskId);
        if (task == null || !RxTask.ACTIVE.equals(task.getStatus())) return 0;
        Map<Long, String> st = new HashMap<>();
        charges.items(ChargeService.SOURCE_RX, List.of(task.getRxId())).forEach(c -> { if (c.sourceItemId() != null) st.put(c.sourceItemId(), c.status()); });
        boolean expired = t.expired(task);
        List<RxTaskItem> free = new ArrayList<>();
        String reason = RxTask.CLOSE_REFUNDED;
        for (RxTaskItem i : t.itemsOf(taskId)) {
            if (!RxTaskItem.RESERVED.equals(i.getStatus())) continue;
            String cs = st.get(i.getRxItemId());
            if (cs == null) { free.add(i); if (!expired) reason = RxTask.CLOSE_CANCELLED; }   // 费用已作废
            else if ("REFUNDED".equals(cs)) free.add(i);
            else if (expired && !"PAID".equals(cs)) { free.add(i); reason = RxTask.CLOSE_EXPIRED; }
        }
        if (free.isEmpty()) return 0;
        int n = t.release(free);
        if (expired) t.cancelUnpaidCharges(task.getRxId());
        t.refresh(taskId, reason);
        return n;
    }
}
