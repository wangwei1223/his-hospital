package com.his.catalog;

import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.dict.DictService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Set;
import java.util.regex.Pattern;

/** 各类医疗字典的字段复制与校验。 */
public final class CatalogServices {
    private CatalogServices() {}

    static final Set<String> DIAG_CATEGORIES = Set.of("WESTERN", "TCM_DISEASE", "TCM_SYNDROME");
    static final Set<String> OP_TYPES = Set.of("SURGERY", "PROCEDURE", "DIAGNOSTIC", "INTERVENTION");
    static final Set<String> REQUEST_TYPES = Set.of("CONSULT", "LAB", "EXAM", "PATH", "TREAT", "SURGERY", "ANES", "NURSING", "BED", "CHECKUP");
    static final Set<String> EXEC_MODES = Set.of("FIXED", "ORDERING");
    static final Set<String> DRUG_CATEGORIES = Set.of("WESTERN", "PATENT", "HERB_PIECE", "HERB_GRANULE");
    static final Set<String> ANTIBACTERIAL = Set.of("NONE", "UNRESTRICTED", "RESTRICTED", "SPECIAL");
    private static final Pattern FREQ_CODE = Pattern.compile("[A-Z][A-Z0-9]{0,19}");

    static void checkDict(DictService dict, String type, String code, String field, boolean required) {
        if (code == null) {
            if (required) throw new BizException("error.validation", field);
            return;
        }
        if (!dict.exists(type, code)) throw new BizException("error.validation", field);
    }

    static void checkDecimals(Integer v, String field) {
        CatalogService.require(v != null && v >= 0 && v <= 4, field);
    }

    static void checkNonNegative(BigDecimal v, String field) {
        CatalogService.require(v == null || v.signum() >= 0, field);
    }

    @Service
    public static class DiagnosisService extends CatalogService<Diagnosis> {
        public DiagnosisService(CatalogMappers.DiagnosisMapper m, SeqService seq) {
            super(m, seq, "DIAG_CODE", Diagnosis::new, "diagnosis");
        }
        @Override protected String mappedEntityType() { return "DIAGNOSIS"; }
        @Override protected void copy(Diagnosis f, Diagnosis t) {
            t.setCategory(f.getCategory() == null ? "WESTERN" : f.getCategory());
            t.setSpecialty(blankToNull(f.getSpecialty()));
        }
        @Override protected void validate(Diagnosis t) { require(DIAG_CATEGORIES.contains(t.getCategory()), "category"); }
    }

    @Service
    public static class ProcedureService extends CatalogService<Procedure> {
        public ProcedureService(CatalogMappers.ProcedureMapper m, SeqService seq) {
            super(m, seq, "PROC_CODE", Procedure::new, "procedure");
        }
        @Override protected String mappedEntityType() { return "PROCEDURE"; }
        @Override protected void copy(Procedure f, Procedure t) {
            t.setOpType(f.getOpType());
            t.setOpLevel(f.getOpLevel());
        }
        @Override protected void validate(Procedure t) {
            require(OP_TYPES.contains(t.getOpType()), "opType");
            require(t.getOpLevel() == null || (t.getOpLevel() >= 1 && t.getOpLevel() <= 4), "opLevel");
        }
    }

    @Service
    public static class ChargeItemService extends CatalogService<ChargeItem> {
        private final DictService dict;
        public ChargeItemService(CatalogMappers.ChargeItemMapper m, SeqService seq, DictService dict) {
            super(m, seq, "CHARGE_CODE", ChargeItem::new, "chargeItem");
            this.dict = dict;
        }
        /** 某费用类别下的启用项目（如床位费 BED），按编码排序。 */
        public java.util.List<ChargeItem> activeByFeeCategory(String feeCategory) {
            return mapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<ChargeItem>()
                    .eq("fee_category", feeCategory).eq("status", 1).orderByAsc("code"));
        }
        @Override protected void copy(ChargeItem f, ChargeItem t) {
            t.setUnit(blankToNull(f.getUnit()));
            t.setFeeCategory(f.getFeeCategory());
            t.setInsuranceClass(blankToNull(f.getInsuranceClass()));
            t.setPriceDecimals(f.getPriceDecimals() == null ? 2 : f.getPriceDecimals());
            t.setQtyDecimals(f.getQtyDecimals() == null ? 0 : f.getQtyDecimals());
            t.setRemark(blankToNull(f.getRemark()));
        }
        @Override protected void validate(ChargeItem t) {
            require(t.getUnit() != null, "unit");
            checkDict(dict, "FEE_CATEGORY", t.getFeeCategory(), "feeCategory", true);
            checkDict(dict, "INSURANCE_CLASS", t.getInsuranceClass(), "insuranceClass", false);
            checkDecimals(t.getPriceDecimals(), "priceDecimals");
            checkDecimals(t.getQtyDecimals(), "qtyDecimals");
        }
    }

    @Service
    public static class ClinicalItemService extends CatalogService<ClinicalItem> {
        private final DictService dict;
        private final ProcedureService procedures;
        public ClinicalItemService(CatalogMappers.ClinicalItemMapper m, SeqService seq, DictService dict, ProcedureService procedures) {
            super(m, seq, "ITEM_CODE", ClinicalItem::new, "clinicalItem");
            this.dict = dict; this.procedures = procedures;
        }
        @Override protected void copy(ClinicalItem f, ClinicalItem t) {
            t.setCategory(f.getCategory());
            t.setRequestType(f.getRequestType());
            t.setExecMode(f.getExecMode() == null ? "FIXED" : f.getExecMode());
            t.setExecDeptId("FIXED".equals(t.getExecMode()) ? f.getExecDeptId() : null);
            t.setUnit(blankToNull(f.getUnit()));
            t.setQtyDecimals(f.getQtyDecimals() == null ? 0 : f.getQtyDecimals());
            t.setForOutpatient(flag(f.getForOutpatient()));
            t.setForEmergency(flag(f.getForEmergency()));
            t.setForInpatient(flag(f.getForInpatient()));
            t.setForCheckup(flag(f.getForCheckup()));
            t.setSpecimen(blankToNull(f.getSpecimen()));
            t.setProcedureCode(blankToNull(f.getProcedureCode()));
            t.setRemark(blankToNull(f.getRemark()));
        }
        @Override protected void validate(ClinicalItem t) {
            checkDict(dict, "ITEM_CATEGORY", t.getCategory(), "category", true);
            require(REQUEST_TYPES.contains(t.getRequestType()), "requestType");
            require(EXEC_MODES.contains(t.getExecMode()), "execMode");
            if ("FIXED".equals(t.getExecMode()) && t.getExecDeptId() == null) throw new BizException("catalog.execDeptRequired");
            require(t.getUnit() != null, "unit");
            checkDecimals(t.getQtyDecimals(), "qtyDecimals");
            checkDict(dict, "SPECIMEN", t.getSpecimen(), "specimen", false);
            if (t.getProcedureCode() != null) procedures.requireByCode(t.getProcedureCode());
        }
    }

    @Service
    public static class DrugService extends CatalogService<Drug> {
        private final DictService dict;
        public DrugService(CatalogMappers.DrugMapper m, SeqService seq, DictService dict) {
            super(m, seq, "DRUG_CODE", Drug::new, "drug");
            this.dict = dict;
        }
        @Override protected void copy(Drug f, Drug t) {
            t.setTradeName(blankToNull(f.getTradeName()));
            t.setDrugCategory(f.getDrugCategory());
            t.setDosageForm(blankToNull(f.getDosageForm()));
            t.setSpec(blankToNull(f.getSpec()));
            t.setManufacturer(blankToNull(f.getManufacturer()));
            t.setApprovalNo(blankToNull(f.getApprovalNo()));
            t.setPackUnit(blankToNull(f.getPackUnit()));
            t.setPackQty(f.getPackQty());
            t.setUnit(blankToNull(f.getUnit()));
            t.setDosePerUnit(f.getDosePerUnit());
            t.setDoseUnit(blankToNull(f.getDoseUnit()));
            t.setPriceDecimals(f.getPriceDecimals() == null ? 4 : f.getPriceDecimals());
            t.setQtyDecimals(f.getQtyDecimals() == null ? 0 : f.getQtyDecimals());
            t.setDefaultRoute(blankToNull(f.getDefaultRoute()));
            t.setDefaultFrequency(blankToNull(f.getDefaultFrequency()));
            t.setDefaultDose(f.getDefaultDose());
            t.setMaxSingleDose(f.getMaxSingleDose());
            t.setMaxDailyDose(f.getMaxDailyDose());
            t.setAntibacterialLevel(f.getAntibacterialLevel() == null ? "NONE" : f.getAntibacterialLevel());
            t.setOtc(flag(f.getOtc()));
            t.setHighAlert(flag(f.getHighAlert()));
            t.setSkinTest(flag(f.getSkinTest()));
            t.setInsuranceClass(blankToNull(f.getInsuranceClass()));
            t.setRemark(blankToNull(f.getRemark()));
            t.setIngredient(blankToNull(f.getIngredient()));
            t.setDrugClass(blankToNull(f.getDrugClass()));
            t.setPedMaxDosePerKg(f.getPedMaxDosePerKg());
            t.setPedMaxDailyPerKg(f.getPedMaxDailyPerKg());
            t.setDecoctMethod(blankToNull(f.getDecoctMethod()));
        }
        @Override protected void validate(Drug t) {
            checkDict(dict, "DECOCT_METHOD", t.getDecoctMethod(), "decoctMethod", false);
            checkNonNegative(t.getPedMaxDosePerKg(), "pedMaxDosePerKg");
            checkNonNegative(t.getPedMaxDailyPerKg(), "pedMaxDailyPerKg");
            require(DRUG_CATEGORIES.contains(t.getDrugCategory()), "drugCategory");
            require(ANTIBACTERIAL.contains(t.getAntibacterialLevel()), "antibacterialLevel");
            checkDict(dict, "DOSAGE_FORM", t.getDosageForm(), "dosageForm", false);
            checkDict(dict, "ROUTE", t.getDefaultRoute(), "defaultRoute", false);
            checkDict(dict, "INSURANCE_CLASS", t.getInsuranceClass(), "insuranceClass", false);
            require(t.getPackUnit() != null, "packUnit");
            require(t.getUnit() != null, "unit");
            require(t.getPackQty() != null && t.getPackQty().signum() > 0, "packQty");
            checkDecimals(t.getPriceDecimals(), "priceDecimals");
            checkDecimals(t.getQtyDecimals(), "qtyDecimals");
            checkNonNegative(t.getDosePerUnit(), "dosePerUnit");
            checkNonNegative(t.getDefaultDose(), "defaultDose");
            checkNonNegative(t.getMaxSingleDose(), "maxSingleDose");
            checkNonNegative(t.getMaxDailyDose(), "maxDailyDose");
        }
    }

    @Service
    public static class MaterialService extends CatalogService<Material> {
        private final DictService dict;
        public MaterialService(CatalogMappers.MaterialMapper m, SeqService seq, DictService dict) {
            super(m, seq, "MATERIAL_CODE", Material::new, "material");
            this.dict = dict;
        }
        @Override protected void copy(Material f, Material t) {
            t.setSpec(blankToNull(f.getSpec()));
            t.setManufacturer(blankToNull(f.getManufacturer()));
            t.setRegistrationNo(blankToNull(f.getRegistrationNo()));
            t.setPackUnit(blankToNull(f.getPackUnit()));
            t.setPackQty(f.getPackQty());
            t.setUnit(blankToNull(f.getUnit()));
            t.setPriceDecimals(f.getPriceDecimals() == null ? 4 : f.getPriceDecimals());
            t.setQtyDecimals(f.getQtyDecimals() == null ? 0 : f.getQtyDecimals());
            t.setBillable(f.getBillable() == null ? 1 : flag(f.getBillable()));
            t.setInsuranceClass(blankToNull(f.getInsuranceClass()));
            t.setRemark(blankToNull(f.getRemark()));
        }
        @Override protected void validate(Material t) {
            require(t.getPackUnit() != null, "packUnit");
            require(t.getUnit() != null, "unit");
            require(t.getPackQty() != null && t.getPackQty().signum() > 0, "packQty");
            checkDecimals(t.getPriceDecimals(), "priceDecimals");
            checkDecimals(t.getQtyDecimals(), "qtyDecimals");
            checkDict(dict, "INSURANCE_CLASS", t.getInsuranceClass(), "insuranceClass", false);
        }
    }

    @Service
    public static class FrequencyService extends CatalogService<Frequency> {
        public FrequencyService(CatalogMappers.FrequencyMapper m, SeqService seq) {
            super(m, seq, null, Frequency::new, "frequency");
        }
        @Override protected String orderColumn() { return "sort_no"; }
        @Override public Frequency create(Frequency form) {
            if (form.getCode() == null || !FREQ_CODE.matcher(form.getCode().trim()).matches())
                throw new BizException("catalog.invalidFrequencyCode");
            return super.create(form);
        }
        @Override protected void copy(Frequency f, Frequency t) {
            t.setTimes(f.getTimes());
            t.setPeriodDays(f.getPeriodDays());
            t.setExecTimes(blankToNull(f.getExecTimes()));
            t.setSortNo(f.getSortNo() == null ? 0 : f.getSortNo());
        }
        @Override protected void validate(Frequency t) {
            require(t.getTimes() == null || (t.getTimes() >= 1 && t.getTimes() <= 24), "times");
            require(t.getPeriodDays() == null || (t.getPeriodDays() >= 1 && t.getPeriodDays() <= 31), "periodDays");
            require(t.getExecTimes() == null || t.getExecTimes().matches("([0-2]\\d:[0-5]\\d)(,[0-2]\\d:[0-5]\\d)*"), "execTimes");
        }
    }
}
