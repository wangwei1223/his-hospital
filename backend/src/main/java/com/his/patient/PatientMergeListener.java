package com.his.patient;

/**
 * 档案合并扩展点：门诊、住院等模块实现此接口，把被合并档案的就诊记录改挂到保留档案下，
 * 保证“合并不丢就诊记录”（PAT-03）。在合并事务内调用。
 */
public interface PatientMergeListener {
    void onMerge(Long keepPatientId, Long mergedPatientId);
}
