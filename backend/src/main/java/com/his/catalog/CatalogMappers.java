package com.his.catalog;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

public final class CatalogMappers {
    private CatalogMappers() {}
    @Mapper public interface DiagnosisMapper extends BaseMapper<Diagnosis> {}
    @Mapper public interface ProcedureMapper extends BaseMapper<Procedure> {}
    @Mapper public interface ChargeItemMapper extends BaseMapper<ChargeItem> {}
    @Mapper public interface ClinicalItemMapper extends BaseMapper<ClinicalItem> {}
    @Mapper public interface ClinicalItemChargeMapper extends BaseMapper<ClinicalItemCharge> {}
    @Mapper public interface DrugMapper extends BaseMapper<Drug> {}
    @Mapper public interface MaterialMapper extends BaseMapper<Material> {}
    @Mapper public interface FrequencyMapper extends BaseMapper<Frequency> {}
    @Mapper public interface CodeMapMapper extends BaseMapper<CodeMap> {}
    @Mapper public interface PriceMapper extends BaseMapper<Price> {}
    @Mapper public interface IcdMapper extends BaseMapper<Icd> {}
}
