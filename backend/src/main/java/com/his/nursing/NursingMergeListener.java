package com.his.nursing;

import com.his.patient.PatientMergeListener;
import org.springframework.stereotype.Component;

/** 患者合并时把体温单、护理记录、护理评估改挂到保留档案。 */
@Component
public class NursingMergeListener implements PatientMergeListener {
    private final NursingEntities.VitalMapper vitals;
    private final NursingEntities.NursingRecordMapper records;
    private final NursingEntities.AssessmentMapper assessments;

    public NursingMergeListener(NursingEntities.VitalMapper vitals, NursingEntities.NursingRecordMapper records,
                                NursingEntities.AssessmentMapper assessments) {
        this.vitals = vitals; this.records = records; this.assessments = assessments;
    }

    @Override
    public void onMerge(Long keepPatientId, Long mergedPatientId) {
        vitals.movePatient(keepPatientId, mergedPatientId);
        records.movePatient(keepPatientId, mergedPatientId);
        assessments.movePatient(keepPatientId, mergedPatientId);
    }
}
