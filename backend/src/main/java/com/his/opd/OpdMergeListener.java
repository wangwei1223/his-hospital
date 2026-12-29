package com.his.opd;

import com.his.patient.PatientMergeListener;
import org.springframework.stereotype.Component;

/** 档案合并时把门诊就诊记录改挂到保留档案。 */
@Component
public class OpdMergeListener implements PatientMergeListener {
    private final OpdMappers.VisitMapper visits;

    public OpdMergeListener(OpdMappers.VisitMapper visits) { this.visits = visits; }

    @Override
    public void onMerge(Long keepPatientId, Long mergedPatientId) {
        visits.movePatient(keepPatientId, mergedPatientId);
    }
}
