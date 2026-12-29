package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.util.List;

import com.his.patient.PatientMergeListener;
import org.springframework.stereotype.Component;

/** 档案合并时把费用、结算单、发票、退费申请、出院结算撤销申请改挂到保留档案。 */
@Component
public class BillingMergeListener implements PatientMergeListener {
    private final BillingMappers.ChargeMapper charges;
    private final BillingMappers.SettlementMapper settlements;
    private final BillingMappers.InvoiceMapper invoices;
    private final BillingMappers.RefundRequestMapper refunds;
    private final BillingMappers.IpUndoMapper undos;
    private final com.his.integrity.SealService seals;

    public BillingMergeListener(BillingMappers.ChargeMapper charges, BillingMappers.SettlementMapper settlements,
                                BillingMappers.InvoiceMapper invoices, BillingMappers.RefundRequestMapper refunds,
                                BillingMappers.IpUndoMapper undos, com.his.integrity.SealService seals) {
        this.seals = seals;
        this.charges = charges; this.settlements = settlements; this.invoices = invoices; this.refunds = refunds; this.undos = undos;
    }

    @Override
    public void onMerge(Long keepPatientId, Long mergedPatientId) {
        // 结算单封签包含患者 ID：合并前封签有效的，迁移后重新封签；已不一致的保持不一致（不借合并洗白）
        List<Long> ids = settlements.selectList(new LambdaQueryWrapper<Settlement>().select(Settlement::getId)
                .eq(Settlement::getPatientId, mergedPatientId)).stream().map(Settlement::getId).toList();
        List<Long> intact = ids.isEmpty() ? List.of() : seals.intactBefore(com.his.integrity.SealService.SETTLEMENT, ids);
        charges.movePatient(keepPatientId, mergedPatientId);
        settlements.movePatient(keepPatientId, mergedPatientId);
        seals.resealAll(com.his.integrity.SealService.SETTLEMENT, intact);
        invoices.movePatient(keepPatientId, mergedPatientId);
        refunds.movePatient(keepPatientId, mergedPatientId);
        undos.movePatient(keepPatientId, mergedPatientId);
    }
}
