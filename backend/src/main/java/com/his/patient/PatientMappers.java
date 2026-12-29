package com.his.patient;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

public final class PatientMappers {
    private PatientMappers() {}
    @Mapper public interface PatientMapper extends BaseMapper<Patient> {}
    @Mapper public interface AllergyMapper extends BaseMapper<Allergy> {}
    @Mapper public interface ChangeLogMapper extends BaseMapper<PatientChangeLog> {}
    @Mapper public interface HistoryMapper extends BaseMapper<PatientHistory> {}
    @Mapper public interface HealthProfileMapper extends BaseMapper<HealthProfile> {}
}
