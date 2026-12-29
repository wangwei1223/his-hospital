package com.his.exam;

import com.his.patient.PatientMergeListener;
import org.springframework.stereotype.Component;

/** 档案合并时把检查检验执行单改挂到保留档案（报告、结果按执行单关联，随之迁移）及危急值记录。 */
@Component
public class ExamMergeListener implements PatientMergeListener {
    private final ExamMappers.OrderMapper orders;
    private final ExamMappers.CriticalMapper criticals;

    public ExamMergeListener(ExamMappers.OrderMapper orders, ExamMappers.CriticalMapper criticals) { this.orders = orders; this.criticals = criticals; }

    @Override
    public void onMerge(Long keepPatientId, Long mergedPatientId) {
        orders.movePatient(keepPatientId, mergedPatientId);
        criticals.movePatient(keepPatientId, mergedPatientId);
    }
}
