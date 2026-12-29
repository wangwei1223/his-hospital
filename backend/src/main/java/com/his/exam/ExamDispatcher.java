package com.his.exam;

import com.his.dict.DictItem;
import com.his.dict.DictService;
import com.his.exam.ExamEntities.ExamOrder;
import com.his.ext.ExtCallException;
import com.his.ext.ExtSystem;
import com.his.ext.exam.ExamGateway;
import com.his.org.Dept;
import com.his.org.DeptService;
import com.his.org.Staff;
import com.his.org.StaffService;
import com.his.patient.Patient;
import com.his.patient.PatientService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 把执行单发给 LIS/PACS（外部调用不在业务事务内）。成功记 sent_at；失败记原因，由定时任务重发。
 * 发送条件：检查已缴费（WAIT_EXAM），检验已采集（COLLECTED），且尚未发送成功。
 */
@Slf4j
@Component
public class ExamDispatcher {
    private static final Set<String> SENDABLE = Set.of(ExamOrder.WAIT_EXAM, ExamOrder.COLLECTED);
    private final ExamOrders o;
    private final ExamGateway gateway;
    private final PatientService patients;
    private final DeptService depts;
    private final StaffService staff;
    private final DictService dicts;
    private final TransactionTemplate tx;

    public ExamDispatcher(ExamOrders o, ExamGateway gateway, PatientService patients, DeptService depts, StaffService staff,
                          DictService dicts, PlatformTransactionManager tm) {
        this.o = o; this.gateway = gateway; this.patients = patients; this.depts = depts; this.staff = staff; this.dicts = dicts;
        this.tx = new TransactionTemplate(tm);
    }

    static ExtSystem target(ExamOrder x) { return ExamOrder.PACS.equals(x.getTarget()) ? ExtSystem.PACS : ExtSystem.LIS; }

    /** @return 是否已发送成功（含之前已发送） */
    public boolean send(Long orderId) {
        ExamOrder x = o.require(orderId);
        if (!SENDABLE.contains(x.getStatus())) return false;
        if (x.getSentAt() != null) return true;
        String error;
        try {
            gateway.send(build(x));
            error = null;
        } catch (ExtCallException e) {
            error = e.isUncertain() ? "TIMEOUT" : ExamOrders.trim(e.getErrCode() + " " + e.getErrMsg(), 200);
        } catch (RuntimeException e) {
            log.warn("发送检查检验申请失败 {}", x.getReqNo(), e);
            error = ExamOrders.trim(e.getClass().getSimpleName() + " " + e.getMessage(), 200);
        }
        String err = error;
        String sentStatus = x.getStatus();
        tx.executeWithoutResult(s -> {
            ExamOrder cur = o.require(orderId);
            if (!sentStatus.equals(cur.getStatus())) return;   // 期间状态已变（如对方已回传签收）
            if (err == null) { cur.setSentAt(LocalDateTime.now()); cur.setSendError(null); }
            else cur.setSendError(err);
            o.save(cur);
        });
        return err == null;
    }

    /** 撤销对方的申请（退费后）。失败只记日志：对方未执行的申请不会产生结果，对账时可见。 */
    public void cancelRemote(ExamOrder x, String reason) {
        try {
            gateway.cancel(target(x), x.getReqNo(), reason);
        } catch (RuntimeException e) {
            log.warn("撤销 {} 申请 {} 失败：{}", x.getTarget(), x.getReqNo(), e.getMessage());
        }
    }

    ExamGateway.Order build(ExamOrder x) {
        Patient p = patients.get(x.getPatientId());
        Dept d = depts.get(x.getDeptId());
        Staff doc = x.getDoctorId() == null ? null : staff.get(x.getDoctorId());
        String specimenName = x.getSpecimen() == null ? null : dicts.items("SPECIMEN", false).stream()
                .filter(i -> i.getItemCode().equals(x.getSpecimen())).map(DictItem::getName).findFirst().orElse(x.getSpecimen());
        return new ExamGateway.Order(target(x), x.getReqNo(), x.getRequestType(), x.getBarcode(), x.getSpecimen(), specimenName,
                new ExamGateway.Patient(p.getPatientNo(), p.getName(), p.getGenderCode(), p.getBirthDate()), x.getVisitType(), x.getVisitNo(),
                d.getCode(), d.getName(), doc == null ? null : doc.getCode(), x.getDoctorName(), x.getClinicalNote(), x.getDiagnosisText(),
                x.getCreatedAt(), o.activeItems(x.getId()).stream().map(i -> new ExamGateway.Item(i.getItemCode(), i.getItemName())).toList());
    }
}
