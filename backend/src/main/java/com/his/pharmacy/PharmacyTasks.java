package com.his.pharmacy;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.billing.ChargeService;
import com.his.common.exception.BizException;
import com.his.pharmacy.PharmacyEntities.RxTask;
import com.his.pharmacy.PharmacyEntities.RxTaskItem;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.*;

/** 调配任务的公共操作：释放预占、按明细状态重算任务状态。不依赖医生站，避免循环依赖。 */
@Component
public class PharmacyTasks {
    final PharmacyMappers.RxTaskMapper tasks;
    final PharmacyMappers.RxTaskItemMapper items;
    private final ChargeService charges;
    private final PharmacyAccess access;

    public PharmacyTasks(PharmacyMappers.RxTaskMapper tasks, PharmacyMappers.RxTaskItemMapper items, ChargeService charges, PharmacyAccess access) {
        this.tasks = tasks; this.items = items; this.charges = charges; this.access = access;
    }

    public RxTask byRx(Long rxId) {
        return tasks.selectOne(new LambdaQueryWrapper<RxTask>().eq(RxTask::getRxId, rxId));
    }

    public RxTask require(Long taskId) {
        RxTask t = tasks.selectById(taskId);
        if (t == null) throw BizException.notFound("rxTask");
        access.require(t.getPharmacyId());
        return t;
    }

    public List<RxTaskItem> itemsOf(Long taskId) {
        return items.selectList(new LambdaQueryWrapper<RxTaskItem>().eq(RxTaskItem::getTaskId, taskId).orderByAsc(RxTaskItem::getId));
    }

    public Map<Long, List<RxTaskItem>> itemsOf(Collection<Long> taskIds) {
        if (taskIds.isEmpty()) return Map.of();
        Map<Long, List<RxTaskItem>> m = new HashMap<>();
        items.selectList(new LambdaQueryWrapper<RxTaskItem>().in(RxTaskItem::getTaskId, taskIds).orderByAsc(RxTaskItem::getId))
                .forEach(i -> m.computeIfAbsent(i.getTaskId(), k -> new ArrayList<>()).add(i));
        return m;
    }

    /** 释放预占的明细，返回释放条数。 */
    public int release(Collection<RxTaskItem> list) {
        int n = 0;
        for (RxTaskItem i : list) if (RxTaskItem.RESERVED.equals(i.getStatus())) n += items.transit(i.getId(), RxTaskItem.RESERVED, RxTaskItem.RELEASED);
        return n;
    }

    /**
     * 按明细重算任务状态：有预占 → ACTIVE；有已发 → DISPENSED；只剩已退 → CLOSED(RETURNED)；全部释放 → CLOSED(reason)。
     */
    public RxTask refresh(Long taskId, String reason) {
        RxTask t = tasks.selectById(taskId);
        Set<String> st = new HashSet<>();
        itemsOf(taskId).forEach(i -> st.add(i.getStatus()));
        String status, close = null;
        if (st.contains(RxTaskItem.RESERVED)) status = RxTask.ACTIVE;
        else if (st.contains(RxTaskItem.DISPENSED)) status = RxTask.DISPENSED;
        else { status = RxTask.CLOSED; close = st.contains(RxTaskItem.RETURNED) ? RxTask.CLOSE_RETURNED : reason; }
        if (RxTask.CLOSED.equals(t.getStatus()) && RxTask.CLOSED.equals(status)) return t;   // 已关闭的保留原因
        if (!Objects.equals(status, t.getStatus()) || !Objects.equals(close, t.getCloseReason())) {
            t.setStatus(status);
            t.setCloseReason(close);
            if (tasks.updateById(t) != 1) throw new BizException("error.concurrentUpdate");
        }
        return t;
    }

    /** 处方是否已过有效期（rxValidDays = 1 为当日有效）。 */
    public boolean expired(RxTask t) {
        return !t.getRxDate().plusDays(access.validDays()).isAfter(LocalDate.now());
    }

    /** 未缴费且未挂到收费单上的费用作废（处方退回、过期后不再出现在收费处）；有已缴费或收费中的不动。 */
    public void cancelUnpaidCharges(Long rxId) {
        List<ChargeService.ChargeInfo> cs = charges.items(ChargeService.SOURCE_RX, List.of(rxId));
        if (!cs.isEmpty() && cs.stream().allMatch(c -> "UNPAID".equals(c.status()) && c.settlementId() == null))
            charges.cancel(ChargeService.SOURCE_RX, rxId);
    }
}
