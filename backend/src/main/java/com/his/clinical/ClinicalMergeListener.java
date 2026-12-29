package com.his.clinical;

import com.his.patient.PatientMergeListener;
import org.springframework.stereotype.Component;

/** 患者合并时把诊断、处方、申请单、住院医嘱（含执行记录）改挂到保留档案。 */
@Component
public class ClinicalMergeListener implements PatientMergeListener {
    private final ClinicalEntities.DiagnosisMapper diagnoses;
    private final ClinicalEntities.PrescriptionMapper rxs;
    private final ClinicalEntities.RequestMapper requests;
    private final IpOrderEntities.IpOrderMapper ipOrders;
    private final IpOrderEntities.IpExecMapper ipExecs;

    public ClinicalMergeListener(ClinicalEntities.DiagnosisMapper diagnoses, ClinicalEntities.PrescriptionMapper rxs,
                                 ClinicalEntities.RequestMapper requests, IpOrderEntities.IpOrderMapper ipOrders,
                                 IpOrderEntities.IpExecMapper ipExecs) {
        this.diagnoses = diagnoses; this.rxs = rxs; this.requests = requests; this.ipOrders = ipOrders; this.ipExecs = ipExecs;
    }

    @Override
    public void onMerge(Long keepPatientId, Long mergedPatientId) {
        diagnoses.movePatient(keepPatientId, mergedPatientId);
        rxs.movePatient(keepPatientId, mergedPatientId);
        requests.movePatient(keepPatientId, mergedPatientId);
        ipOrders.movePatient(keepPatientId, mergedPatientId);
        ipExecs.movePatient(keepPatientId, mergedPatientId);
    }
}
