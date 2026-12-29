package com.his.clinical;

import com.his.clinical.IpOrderEntities.IpExec;
import com.his.clinical.IpOrderEntities.IpOrder;
import com.his.ipd.AdmissionHook;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 医嘱侧的转出 / 出院核对（IPD-03、IPD-13）。
 * 阻断：未校对的医嘱（新开、停止待校对）、计划时间已到或临时医嘱的未执行记录（须执行或标记不执行）。
 * 提醒：医生未下达的草稿。通过后停止全部长期医嘱，转科 / 出院医嘱置为已完成。
 */
@Component
@Order(10)
public class ClinicalAdmissionHook implements AdmissionHook {
    static final int MAX_DETAILS = 20;
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    private final InpatientOrderService orders;
    private final InpatientExecService exec;

    public ClinicalAdmissionHook(InpatientOrderService orders, InpatientExecService exec) {
        this.orders = orders;
        this.exec = exec;
    }

    @Override
    public List<Issue> transferIssues(Long admissionId, LocalDateTime at) { return issues(admissionId, at); }

    @Override
    public List<Issue> dischargeIssues(Long admissionId, LocalDateTime at) { return issues(admissionId, at); }

    private List<Issue> issues(Long admissionId, LocalDateTime at) {
        List<Issue> out = new ArrayList<>();
        List<IpOrder> unverified = orders.unhandled(admissionId, Set.of(IpOrder.SUBMITTED, IpOrder.STOP_PENDING));
        if (!unverified.isEmpty()) out.add(Issue.block("UNVERIFIED_ORDERS", names(unverified), unverified.size()));
        List<IpExec> execs = exec.mustHandle(admissionId, at);
        if (!execs.isEmpty()) {
            Map<Long, IpOrder> om = orders.unhandled(admissionId, Set.of(IpOrder.VERIFIED, IpOrder.STOPPED, IpOrder.STOP_PENDING,
                    IpOrder.COMPLETED)).stream().collect(Collectors.toMap(IpOrder::getId, Function.identity()));
            out.add(Issue.block("PENDING_EXECS", limit(execs.stream().map(e -> e.getPlanAt().format(HM) + " "
                    + (om.containsKey(e.getOrderId()) ? om.get(e.getOrderId()).getItemName() : "")).toList()), execs.size()));
        }
        List<IpOrder> drafts = orders.unhandled(admissionId, Set.of(IpOrder.DRAFT));
        if (!drafts.isEmpty()) out.add(Issue.warn("DRAFT_ORDERS", names(drafts), drafts.size()));
        return out;
    }

    private static List<String> names(List<IpOrder> list) {
        return limit(list.stream().map(o -> o.getOrderNo() + " " + o.getItemName()).toList());
    }

    /** 明细最多列 20 条（Issue.count 仍为总数）。 */
    private static List<String> limit(List<String> l) {
        return l.size() <= MAX_DETAILS ? l : l.subList(0, MAX_DETAILS);
    }

    @Override
    public void onTransferOut(Long admissionId, Long orderId, LocalDateTime at) { orders.stopAllFor(admissionId, orderId, at, "TRANSFER"); }

    @Override
    public void onDischarge(Long admissionId, Long orderId, LocalDateTime at) { orders.stopAllFor(admissionId, orderId, at, "DISCHARGE"); }
}
