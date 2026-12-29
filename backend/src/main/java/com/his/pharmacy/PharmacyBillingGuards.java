package com.his.pharmacy;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.billing.Charge;
import com.his.billing.ChargePayableGuard;
import com.his.billing.ChargeRefundGuard;
import com.his.billing.ChargeService;
import com.his.common.exception.BizException;
import com.his.pharmacy.PharmacyEntities.RxTask;
import com.his.pharmacy.PharmacyEntities.RxTaskItem;
import org.springframework.stereotype.Component;

import java.util.*;

/** 处方费用的收费 / 退费校验。 */
public final class PharmacyBillingGuards {
    private PharmacyBillingGuards() {}

    /**
     * 能否收费：PRE 模式须药师审核通过；任何模式下已关闭（作废、退回、过期）或已过有效期的不能收。
     * 第 5 步之前签发的处方没有调配任务，不拦截。
     */
    @Component
    public static class Payable implements ChargePayableGuard {
        private final PharmacyTasks t;
        private final PharmacyAccess access;
        public Payable(PharmacyTasks t, PharmacyAccess access) { this.t = t; this.access = access; }

        @Override public String sourceType() { return ChargeService.SOURCE_RX; }

        @Override
        public Map<Long, String> blocked(Collection<Long> rxIds) {
            if (rxIds.isEmpty()) return Map.of();
            boolean pre = access.preReview();
            Map<Long, String> m = new HashMap<>();
            for (RxTask x : t.tasks.selectList(new LambdaQueryWrapper<RxTask>().in(RxTask::getRxId, rxIds))) {
                String why = null;
                if (RxTask.REJECTED.equals(x.getReviewStatus())) why = "REJECTED";
                else if (RxTask.CLOSED.equals(x.getStatus())) why = RxTask.CLOSE_EXPIRED.equals(x.getCloseReason()) ? "EXPIRED" : "CLOSED";
                else if (RxTask.ACTIVE.equals(x.getStatus()) && t.expired(x)) why = "EXPIRED";
                else if (pre && RxTask.PENDING.equals(x.getReviewStatus())) why = "PENDING_REVIEW";
                if (why != null) m.put(x.getRxId(), why);
            }
            return m;
        }
    }

    /** 已发出的药品要先在药房退药（退药后自动生成退费申请），不能直接退费。 */
    @Component
    public static class Refund implements ChargeRefundGuard {
        private final PharmacyTasks t;
        public Refund(PharmacyTasks t) { this.t = t; }

        @Override public String sourceType() { return ChargeService.SOURCE_RX; }

        @Override
        public void check(List<Charge> charges) {
            Map<Long, Charge> byItem = new HashMap<>();
            charges.stream().filter(c -> c.getSourceItemId() != null).forEach(c -> byItem.put(c.getSourceItemId(), c));
            if (byItem.isEmpty()) return;
            for (RxTaskItem i : t.items.selectList(new LambdaQueryWrapper<RxTaskItem>().in(RxTaskItem::getRxItemId, byItem.keySet())))
                if (RxTaskItem.DISPENSED.equals(i.getStatus())) throw new BizException("pharmacy.returnFirst", i.getDrugName());
        }
    }
}
