package com.his.exam;

import com.his.billing.Charge;
import com.his.billing.ChargeRefundGuard;
import com.his.billing.ChargeService;
import com.his.common.exception.BizException;
import com.his.exam.ExamEntities.ExamOrder;
import com.his.exam.ExamEntities.ExamOrderItem;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 已执行（标本已采集、已签收、检查已做或已出报告）的检查检验不能直接退费，须医技科室先撤销执行；
 * 未执行的可以退，退费后自动撤销 LIS/PACS 的申请。治疗处置等不经本模块的申请不拦截。
 */
@Component
public class ExamRefundGuard implements ChargeRefundGuard {
    private final ExamOrders o;

    public ExamRefundGuard(ExamOrders o) { this.o = o; }

    @Override public String sourceType() { return ChargeService.SOURCE_REQ; }

    @Override
    public void check(List<Charge> charges) {
        Map<Long, List<Charge>> by = new HashMap<>();
        charges.forEach(c -> by.computeIfAbsent(c.getSourceId(), k -> new ArrayList<>()).add(c));
        for (ExamOrder x : o.byRequests(by.keySet())) {
            if (!ExamOrder.EXECUTED.contains(x.getStatus())) continue;
            Set<Long> active = new HashSet<>();
            o.activeItems(x.getId()).forEach(i -> active.add(i.getRequestItemId()));
            boolean hit = by.get(x.getRequestId()).stream().anyMatch(c -> c.getSourceItemId() == null || active.contains(c.getSourceItemId()));
            if (hit) throw new BizException("exam.revokeFirst", x.getReqNo(), names(x));
        }
    }

    private String names(ExamOrder x) {
        return String.join("、", o.activeItems(x.getId()).stream().map(ExamOrderItem::getItemName).toList());
    }
}
