package com.his.pharmacy;

import com.his.patient.PatientMergeListener;
import org.springframework.stereotype.Component;

/** 档案合并时把调配任务、退药单、住院领药 / 退药明细改挂到保留档案。 */
@Component
public class PharmacyMergeListener implements PatientMergeListener {
    private final PharmacyMappers.RxTaskMapper tasks;
    private final PharmacyMappers.DrugReturnMapper returns;
    private final IpPharmacyEntities.IpReqItemMapper ipItems;
    private final IpPharmacyEntities.IpReturnItemMapper ipReturns;

    public PharmacyMergeListener(PharmacyMappers.RxTaskMapper tasks, PharmacyMappers.DrugReturnMapper returns,
                                 IpPharmacyEntities.IpReqItemMapper ipItems, IpPharmacyEntities.IpReturnItemMapper ipReturns) {
        this.tasks = tasks; this.returns = returns; this.ipItems = ipItems; this.ipReturns = ipReturns;
    }

    @Override
    public void onMerge(Long keepPatientId, Long mergedPatientId) {
        tasks.movePatient(keepPatientId, mergedPatientId);
        returns.movePatient(keepPatientId, mergedPatientId);
        ipItems.movePatient(keepPatientId, mergedPatientId);
        ipReturns.movePatient(keepPatientId, mergedPatientId);
    }
}
