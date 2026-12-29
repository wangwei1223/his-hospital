package com.his.ipd;

import com.his.patient.PatientMergeListener;
import org.springframework.stereotype.Component;

/** 档案合并时把入院证、住院记录、每日计费记录改挂到保留档案。 */
@Component
public class IpdMergeListener implements PatientMergeListener {
    private final IpdMappers.NoticeMapper notices;
    private final IpdMappers.AdmissionMapper admissions;
    private final IpdMappers.DayChargeMapper dayCharges;

    public IpdMergeListener(IpdMappers.NoticeMapper notices, IpdMappers.AdmissionMapper admissions, IpdMappers.DayChargeMapper dayCharges) {
        this.notices = notices; this.admissions = admissions; this.dayCharges = dayCharges;
    }

    @Override
    public void onMerge(Long keepPatientId, Long mergedPatientId) {
        notices.movePatient(keepPatientId, mergedPatientId);
        admissions.movePatient(keepPatientId, mergedPatientId);
        dayCharges.movePatient(keepPatientId, mergedPatientId);
    }
}
