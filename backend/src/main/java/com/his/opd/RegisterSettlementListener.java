package com.his.opd;

import com.his.billing.Settlement;
import com.his.billing.SettlementListener;
import com.his.common.exception.BizException;
import com.his.ext.ExtCallException;
import com.his.ext.insurance.InsuranceClient;
import com.his.security.CurrentUser;
import com.his.system.service.ParamService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;

/** 挂号费结算结果 → 更新就诊状态（在收费事务内执行）。医保挂号撤销（2202）在事务提交后调用。 */
@Slf4j
@Component
public class RegisterSettlementListener implements SettlementListener {
    private final OpdMappers.VisitMapper visits;
    private final ScheduleService schedules;
    private final InsuranceClient ins;
    private final ParamService params;

    public RegisterSettlementListener(OpdMappers.VisitMapper visits, ScheduleService schedules, InsuranceClient ins, ParamService params) {
        this.visits = visits; this.schedules = schedules; this.ins = ins; this.params = params;
    }

    @Override public String bizType() { return RegistrationService.BIZ_TYPE; }

    @Override
    public void onSettled(Settlement s) {
        Visit v = owned(s);
        if (v == null || !Visit.PAYING.equals(v.getStatus())) return;
        v.setQueueNo(schedules.assignQueueNo(schedules.slot(v.getSlotId())));
        v.setStatus(Visit.REGISTERED);
        v.setRegisteredAt(LocalDateTime.now());
        Long by = CurrentUser.idOrNull();
        v.setRegisteredBy(by != null ? by : s.getCashierId());
        // 不要求签到时，当天的号缴费后直接进入候诊队列
        if (!params.getBool("opd.checkInRequired", true) && v.getVisitDate().equals(java.time.LocalDate.now())) QueueService.autoCheckIn(v);
        update(v);
    }

    @Override
    public void onCancelled(Settlement s) {
        Visit v = owned(s);
        if (v == null || !Visit.PAYING.equals(v.getStatus())) return;
        String psnNo = v.getInsPsnNo(), mdtrtId = v.getInsMdtrtId();
        rollbackPaying(visits, schedules, v);
        afterCommitCancelIns(psnNo, mdtrtId, v.getVisitNo());
    }

    @Override
    public void onRefunded(Settlement original, Settlement refund) {
        Visit v = owned(original);
        if (v == null || !RegistrationService.NOT_SEEN.contains(v.getStatus())) return;
        String psnNo = v.getInsPsnNo(), mdtrtId = v.getInsMdtrtId();
        v.setStatus(Visit.CANCELLED);
        v.setCancelledAt(LocalDateTime.now());
        v.setCancelledBy(CurrentUser.idOrNull());
        v.setCancelReason(refund.getRemark());
        update(v);
        schedules.release(v.getSlotId());
        afterCommitCancelIns(psnNo, mdtrtId, v.getVisitNo());
    }

    /**
     * 缴费未完成时回退：由预约转来的回到已预约（保留号源），直接挂号的作废并释放号源。清除医保就诊信息。
     * 仅对 PAYING 状态生效，重复调用无副作用。
     */
    static void rollbackPaying(OpdMappers.VisitMapper visits, ScheduleService schedules, Visit v) {
        if (!Visit.PAYING.equals(v.getStatus())) return;
        if (Integer.valueOf(1).equals(v.getBooked())) {
            // 回到预约：清除本次缴费信息，下次取号重新生成；作废的结算单仍可按就诊 ID 查到
            v.setSettlementId(null);
            v.setSettleType(null);
            v.setInsPsnNo(null);
            v.setInsInsutype(null);
            v.setInsMdtrtId(null);
            v.setInsCertType(null);
            v.setInsCertNoEnc(null);
            v.setStatus(Visit.BOOKED);
            if (visits.updateById(v) != 1) throw new BizException("error.concurrentUpdate");
        } else {
            v.setStatus(Visit.CANCELLED);
            v.setCancelledAt(LocalDateTime.now());
            v.setCancelledBy(CurrentUser.idOrNull());
            if (visits.updateById(v) != 1) throw new BizException("error.concurrentUpdate");
            schedules.release(v.getSlotId());
        }
    }

    private Visit owned(Settlement s) {
        if (s.getVisitId() == null) return null;
        Visit v = visits.selectById(s.getVisitId());
        return v != null && s.getId().equals(v.getSettlementId()) ? v : null;
    }

    private void update(Visit v) {
        if (visits.updateById(v) != 1) throw new BizException("error.concurrentUpdate");
    }

    private void afterCommitCancelIns(String psnNo, String mdtrtId, String visitNo) {
        if (mdtrtId == null) return;
        Runnable r = () -> {
            try {
                ins.cancelRegister(psnNo, mdtrtId, visitNo);
            } catch (ExtCallException e) {
                log.warn("撤销医保挂号失败 visitNo={}：{}", visitNo, e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { r.run(); }
            });
        } else r.run();
    }
}
