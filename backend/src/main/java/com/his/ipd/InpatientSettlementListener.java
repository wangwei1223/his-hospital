package com.his.ipd;

import com.his.billing.Settlement;
import com.his.billing.SettlementListener;
import com.his.billing.SettlementService;
import com.his.ipd.IpdEntities.Admission;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 出院结算结果：结算完成 → 住院记录"已结算"；待缴费单作废 → 清除结算单关联；撤销结算 → 回到"已出院待结算"。
 * 在收费事务内执行；不注入 SettlementService / AdmissionService（避免循环依赖）。
 */
@Slf4j
@Component
public class InpatientSettlementListener implements SettlementListener {
    private final IpdMappers.AdmissionMapper admissions;

    public InpatientSettlementListener(IpdMappers.AdmissionMapper admissions) { this.admissions = admissions; }

    @Override
    public String bizType() { return SettlementService.BIZ_INPATIENT; }

    @Override
    public void onSettled(Settlement s) {
        if (admissions.transit(s.getVisitId(), Admission.DISCHARGED, Admission.SETTLED) != 1) {
            log.error("出院结算完成但住院记录不是待结算状态 settleNo={} admissionId={}", s.getSettleNo(), s.getVisitId());
            return;
        }
        Admission a = admissions.selectById(s.getVisitId());
        a.setSettlementId(s.getId());
        a.setSettledAt(LocalDateTime.now());
        admissions.updateById(a);
    }

    @Override
    public void onCancelled(Settlement s) {
        Admission a = admissions.selectById(s.getVisitId());
        if (a == null || !s.getId().equals(a.getSettlementId())) return;
        a.setSettlementId(null);
        admissions.updateById(a);
    }

    @Override
    public void onRefunded(Settlement original, Settlement refund) {
        admissions.transit(original.getVisitId(), Admission.SETTLED, Admission.DISCHARGED);
        Admission a = admissions.selectById(original.getVisitId());
        a.setSettlementId(null);
        a.setSettledAt(null);
        admissions.updateById(a);
    }
}
