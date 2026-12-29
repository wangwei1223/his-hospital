package com.his.exam;

import com.his.clinical.RequestExamHook;
import com.his.exam.ExamEntities.ExamOrder;
import com.his.exam.ExamEntities.ExamOrderItem;
import com.his.exam.ExamEntities.ExamReport;
import com.his.common.exception.BizException;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.*;

/** 医生站签发检查检验申请时建执行单（待缴费），作废时撤销；查询执行与报告状态。住院申请不缴费，由病区采集。 */
@Component
public class ExamRequestHookImpl implements RequestExamHook {
    private static final Set<String> TYPES = Set.of("LAB", "EXAM", "PATH");
    private final ExamOrders o;
    private final CollectService collect;
    private final ExamDispatcher dispatcher;

    public ExamRequestHookImpl(ExamOrders o, @Lazy CollectService collect, @Lazy ExamDispatcher dispatcher) {
        this.o = o; this.collect = collect; this.dispatcher = dispatcher;
    }

    @Override public boolean handles(String requestType) { return TYPES.contains(requestType); }

    @Override
    public void submitted(RequestInfo r) {
        ExamOrder x = new ExamOrder();
        x.setRequestId(r.requestId());
        x.setReqNo(r.reqNo());
        x.setRequestType(r.requestType());
        x.setTarget("EXAM".equals(r.requestType()) ? ExamOrder.PACS : ExamOrder.LIS);
        x.setVisitType(r.visitType());
        x.setVisitId(r.visitId());
        x.setVisitNo(r.visitNo());
        x.setPatientId(r.patientId());
        x.setDeptId(r.deptId());
        x.setDoctorId(r.doctorId());
        x.setDoctorName(r.doctorName());
        x.setExecDeptId(r.execDeptId());
        x.setSpecimen(r.specimen());
        x.setClinicalNote(r.clinicalNote());
        x.setDiagnosisText(r.diagnosisText());
        x.setStatus(ExamOrder.NEW);
        o.orders.insert(x);
        for (ItemInfo i : r.items()) {
            ExamOrderItem it = new ExamOrderItem();
            it.setOrderId(x.getId());
            it.setRequestItemId(i.itemId());
            it.setItemCode(i.itemCode());
            it.setItemName(i.itemName());
            it.setItemNameEn(i.itemNameEn());
            it.setStatus(ExamOrderItem.ACTIVE);
            o.items.insert(it);
        }
    }

    @Override
    public void cancelled(Long requestId) {
        ExamOrder x = o.byRequest(requestId);
        if (x == null || !ExamOrder.NEW.equals(x.getStatus())) return;
        x.setStatus(ExamOrder.CANCELLED);
        x.setCancelReason("DOCTOR");
        o.save(x);
    }

    @Override
    public void released(Long requestId) {
        ExamOrder x = require(requestId);
        if (!ExamOrder.NEW.equals(x.getStatus())) return;
        x.setPaidAt(LocalDateTime.now());
        x.setStatus(x.needsSpecimen() ? ExamOrder.WAIT_COLLECT : ExamOrder.WAIT_EXAM);
        o.save(x);
        if (!x.needsSpecimen()) afterCommit(() -> dispatcher.send(x.getId()));
    }

    @Override
    public List<SpecimenLabel> labels(Collection<Long> requestIds) {
        List<ExamOrder> list = o.byRequests(requestIds);
        if (list.isEmpty()) return List.of();
        return collect.labels(list.stream().map(ExamOrder::getId).toList()).stream().map(l -> {
            ExamOrder x = list.stream().filter(y -> y.getId().equals(l.orderId())).findFirst().orElseThrow();
            return new SpecimenLabel(x.getRequestId(), x.getId(), l.barcode(), l.specimen(), l.container(), l.reqNo(),
                    l.items().stream().map(i -> new ItemInfo(null, i.itemCode(), i.itemName(), i.itemNameEn())).toList());
        }).toList();
    }

    @Override
    public void collect(Long requestId) {
        ExamOrder x = require(requestId);
        List<Long> done = collect.collect(List.of(x.getId()));
        afterCommit(() -> done.forEach(dispatcher::send));
    }

    @Override
    public void revoke(Long requestId, String reason) {
        ExamOrder x = o.byRequest(requestId);
        if (x == null || Set.of(ExamOrder.CANCELLED, ExamOrder.REVOKED).contains(x.getStatus())) return;
        if (ExamOrder.EXECUTED.contains(x.getStatus())) throw new BizException("exam.executedCannotCancel", x.getReqNo());
        boolean sent = x.getSentAt() != null;
        x.setStatus(ExamOrder.CANCELLED);
        x.setCancelReason("DOCTOR");
        o.save(x);
        if (sent) afterCommit(() -> dispatcher.cancelRemote(x, reason));
    }

    private ExamOrder require(Long requestId) {
        ExamOrder x = o.byRequest(requestId);
        if (x == null) throw BizException.notFound("exam order");
        return x;
    }

    private static void afterCommit(Runnable r) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) { r.run(); return; }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { r.run(); }
        });
    }

    @Override
    public Map<Long, ExamStatus> status(Collection<Long> requestIds) {
        List<ExamOrder> list = o.byRequests(requestIds);
        Map<Long, ExamReport> reps = o.reportsByOrder(list.stream().map(ExamOrder::getId).toList());
        Map<Long, ExamStatus> m = new HashMap<>();
        list.forEach(x -> m.put(x.getRequestId(), o.status(x, reps.get(x.getId()))));
        return m;
    }
}
