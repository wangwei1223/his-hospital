package com.his.catalog;

import com.his.catalog.CatalogServices.*;
import com.his.common.exception.BizException;
import com.his.imports.ImportColumn;
import com.his.imports.ImportRow;
import com.his.imports.ImportType;
import com.his.org.DeptService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.his.imports.ImportColumn.*;

/**
 * 医疗字典与价格的批量导入。字典按编码"有则更新、无则新增"，表中没有的列保持原值；
 * 价格导入只生成待审批的调价申请。
 */
public final class CatalogImporters {
    private CatalogImporters() {}

    static final Option[] DIAG_CATEGORY = {opt("WESTERN", "西医诊断", "Western Medicine"), opt("TCM_DISEASE", "中医病名", "TCM Disease"),
            opt("TCM_SYNDROME", "中医证候", "TCM Syndrome")};
    static final Option[] OP_TYPE = {opt("SURGERY", "手术", "Surgery"), opt("PROCEDURE", "治疗性操作", "Therapeutic Procedure"),
            opt("DIAGNOSTIC", "诊断性操作", "Diagnostic Procedure"), opt("INTERVENTION", "介入", "Interventional")};
    static final Option[] REQUEST_TYPE = {opt("CONSULT", "诊查", "Consultation"), opt("LAB", "检验", "Laboratory"), opt("EXAM", "检查", "Examination"),
            opt("PATH", "病理", "Pathology"), opt("TREAT", "治疗", "Treatment"), opt("SURGERY", "手术", "Surgery"), opt("ANES", "麻醉", "Anesthesia"),
            opt("NURSING", "护理", "Nursing"), opt("BED", "床位", "Bed"), opt("CHECKUP", "体检", "Health Check-up")};
    static final Option[] EXEC_MODE = {opt("FIXED", "固定执行科室", "Fixed Executing Dept"), opt("ORDERING", "开单科室执行", "Ordering Dept Executes")};
    static final Option[] DRUG_CATEGORY = {opt("WESTERN", "西药", "Western Medicine"), opt("PATENT", "中成药", "Chinese Patent Medicine"),
            opt("HERB_PIECE", "中药饮片", "Chinese Herbal Pieces"), opt("HERB_GRANULE", "中药配方颗粒", "Herbal Formula Granules")};
    static final Option[] ANTIBACTERIAL = {opt("NONE", "非抗菌药物", "Not Antimicrobial"), opt("UNRESTRICTED", "非限制使用级", "Unrestricted"),
            opt("RESTRICTED", "限制使用级", "Restricted"), opt("SPECIAL", "特殊使用级", "Special Use")};
    static final Option[] PRICE_ITEM_TYPE = {opt("CHARGE", "收费项目", "Charge Item"), opt("DRUG", "药品", "Drug"), opt("MATERIAL", "耗材", "Consumable")};
    static final Option[] CHARGE_LINE_TYPE = {opt("CHARGE", "收费项目", "Charge Item"), opt("MATERIAL", "耗材", "Consumable")};
    static final Option[] MAP_ENTITY = {opt("DIAGNOSIS", "诊断", "Diagnosis"), opt("PROCEDURE", "手术操作", "Procedure"),
            opt("ITEM", "诊疗项目", "Clinical Item"), opt("CHARGE", "收费项目", "Charge Item"), opt("DRUG", "药品", "Drug"),
            opt("MATERIAL", "耗材", "Consumable"), opt("ROUTE", "用药途径", "Route")};
    static final Option[] MAP_RELATION = {opt("EQUIVALENT", "一致", "Equivalent"), opt("BROADER", "外部码范围更宽", "External Code Broader"),
            opt("NARROWER", "外部码范围更窄", "External Code Narrower"), opt("NAME_CHANGED", "名称版本差异", "Name Differs by Version")};

    // ---------------------------------------------------------------- 通用：按编码新增或更新

    abstract static class CatalogImporter<T extends CatalogEntity> implements ImportType {
        protected final CatalogService<T> svc;
        private final Supplier<T> factory;
        CatalogImporter(CatalogService<T> svc, Supplier<T> factory) { this.svc = svc; this.factory = factory; }

        @Override public String group() { return "CATALOG"; }

        /** 编码、名称、英文名 + 类型特有列 + 是否启用。 */
        @Override public List<ImportColumn> columns() {
            List<ImportColumn> c = new ArrayList<>();
            c.add(text("code", "编码", "Code", 16).hint("留空自动编号；已存在则更新", "Blank: automatic code; existing code: update"));
            c.add(text("name", nameLabel(false), nameLabel(true), 200).requiredForNew());
            c.add(text("nameEn", "英文名称", "English Name", 300));
            c.addAll(specific());
            c.add(bool("status", "是否启用", "Active"));
            return c;
        }
        protected String nameLabel(boolean en) { return en ? "Name" : "名称"; }
        protected abstract List<ImportColumn> specific();
        /** 只设置文件中存在的列。 */
        protected abstract void fill(ImportRow r, T f, boolean creating);
        protected void after(ImportRow r, T saved) {}

        @Override public List<String> notes(boolean en) {
            return en ? List.of("Rows whose code exists update that entry. Blank cells and missing columns keep the current values; to clear a field, edit it on the page.")
                    : List.of("编码已存在的行会更新该条目。空白单元格和表中没有的列保持原值；如需清空某个字段，请在页面上修改。");
        }

        @Override public Outcome apply(ImportRow r, Map<String, Object> state) {
            String code = r.str("code");
            T existing = code == null ? null : svc.findByCode(code);
            T f = existing != null ? existing : factory.get();
            if (existing == null) requireForNew(r);
            f.setCode(code);
            if (r.has("name")) f.setName(r.str("name"));
            if (r.has("nameEn")) f.setNameEn(r.str("nameEn"));
            fill(r, f, existing == null);
            T saved = existing == null ? svc.create(f) : svc.update(existing.getId(), f);
            Integer status = r.flag("status");
            if (status != null && !status.equals(saved.getStatus())) svc.setStatus(saved.getId(), status);
            after(r, saved);
            return existing == null ? Outcome.CREATED : Outcome.UPDATED;
        }
    }

    static void str(ImportRow r, String k, Consumer<String> s) { if (r.has(k)) s.accept(r.str(k)); }
    static void dec(ImportRow r, String k, Consumer<BigDecimal> s) { if (r.has(k)) s.accept(r.dec(k)); }
    static void num(ImportRow r, String k, Consumer<Integer> s) { if (r.has(k)) s.accept(r.integer(k)); }

    /** 是/否 列；新增时留空取默认值。 */
    static void flag(ImportRow r, String k, Consumer<Integer> s, boolean creating, int defaultValue) {
        if (r.has(k) && r.flag(k) != null) s.accept(r.flag(k));
        else if (creating) s.accept(defaultValue);
    }

    /** 诊断、手术操作的一列外部编码（ICD）：有值则补充映射（已存在则跳过），并设为默认映射。 */
    static List<ImportColumn> mapColumns(String defaultSystem) {
        return List.of(
                dict("mapSystem", "ICD 编码体系", "ICD Code System", "CODE_SYSTEM").hint("留空默认 " + defaultSystem, "Blank defaults to " + defaultSystem),
                text("mapVersion", "ICD 版本", "ICD Version", 20).hint("填写 ICD 编码时必填，如 2.0", "Required with an ICD code, e.g. 2.0"),
                text("mapCode", "ICD 编码", "ICD Code", 64));
    }

    static void saveMapping(CodeMapService maps, String entityType, String defaultSystem, ImportRow r, CatalogEntity saved) {
        String ext = r.str("mapCode");
        if (ext == null) return;
        String system = r.str("mapSystem") == null ? defaultSystem : r.str("mapSystem");
        String version = r.str("mapVersion");
        if (version == null) throw new BizException("error.validation", "mapVersion");
        boolean exists = maps.list(entityType, saved.getCode()).stream().anyMatch(m -> m.getCodeSystem().equals(system)
                && m.getCodeVersion().equals(version) && m.getExternalCode().equals(ext));
        if (exists) return;
        CodeMap m = new CodeMap();
        m.setEntityType(entityType);
        m.setInternalCode(saved.getCode());
        m.setCodeSystem(system);
        m.setCodeVersion(version);
        m.setExternalCode(ext);
        m.setExternalName(saved.getName());
        m.setIsDefault(1);
        maps.save(null, m);
    }

    // ---------------------------------------------------------------- 字典

    @Component
    public static class DiagnosisImporter extends CatalogImporter<Diagnosis> {
        private static final String SYSTEM = "ICD10-CN";
        private final CodeMapService maps;
        public DiagnosisImporter(DiagnosisService s, CodeMapService maps) { super(s, Diagnosis::new); this.maps = maps; }
        @Override public String code() { return "DIAGNOSIS"; }
        @Override public int sortNo() { return 110; }
        @Override public String name(boolean en) { return en ? "Diagnoses" : "诊断字典"; }
        @Override public String permission() { return "catalog:diagnosis:edit"; }
        @Override protected String nameLabel(boolean en) { return en ? "Diagnosis Name" : "诊断名称"; }
        @Override protected List<ImportColumn> specific() {
            List<ImportColumn> c = new ArrayList<>(List.of(
                    options("category", "类别", "Category", DIAG_CATEGORY).hint("留空默认西医诊断", "Blank defaults to Western Medicine"),
                    text("specialty", "所属专业", "Specialty", 50)));
            c.addAll(mapColumns(SYSTEM));
            return c;
        }
        @Override protected void fill(ImportRow r, Diagnosis f, boolean creating) {
            str(r, "category", f::setCategory);
            str(r, "specialty", f::setSpecialty);
        }
        @Override protected void after(ImportRow r, Diagnosis saved) { saveMapping(maps, "DIAGNOSIS", SYSTEM, r, saved); }
    }

    @Component
    public static class ProcedureImporter extends CatalogImporter<Procedure> {
        private static final String SYSTEM = "ICD9CM3-CN";
        private final CodeMapService maps;
        public ProcedureImporter(ProcedureService s, CodeMapService maps) { super(s, Procedure::new); this.maps = maps; }
        @Override public String code() { return "PROCEDURE"; }
        @Override public int sortNo() { return 120; }
        @Override public String name(boolean en) { return en ? "Procedures" : "手术操作"; }
        @Override public String permission() { return "catalog:procedure:edit"; }
        @Override protected List<ImportColumn> specific() {
            List<ImportColumn> c = new ArrayList<>(List.of(
                    options("opType", "操作类型", "Operation Type", OP_TYPE).required(),
                    integer("opLevel", "手术分级", "Surgery Level").hint("1-4", "1-4")));
            c.addAll(mapColumns(SYSTEM));
            return c;
        }
        @Override protected void fill(ImportRow r, Procedure f, boolean creating) {
            str(r, "opType", f::setOpType);
            num(r, "opLevel", f::setOpLevel);
        }
        @Override protected void after(ImportRow r, Procedure saved) { saveMapping(maps, "PROCEDURE", SYSTEM, r, saved); }
    }

    @Component
    public static class ChargeItemImporter extends CatalogImporter<ChargeItem> {
        public ChargeItemImporter(ChargeItemService s) { super(s, ChargeItem::new); }
        @Override public String code() { return "CHARGE"; }
        @Override public int sortNo() { return 130; }
        @Override public String name(boolean en) { return en ? "Charge Items" : "收费项目"; }
        @Override public String permission() { return "catalog:charge:edit"; }
        @Override protected List<ImportColumn> specific() {
            return List.of(
                    text("unit", "计价单位", "Billing Unit", 20).requiredForNew(),
                    dict("feeCategory", "费用类别", "Fee Category", "FEE_CATEGORY").requiredForNew(),
                    dict("insuranceClass", "医保类别", "Insurance Class", "INSURANCE_CLASS"),
                    integer("priceDecimals", "单价小数位", "Price Decimals").hint("0-4，留空默认 2", "0-4, blank defaults to 2"),
                    integer("qtyDecimals", "数量小数位", "Quantity Decimals").hint("0-4，留空默认 0", "0-4, blank defaults to 0"),
                    text("remark", "备注", "Remark", 300));
        }
        @Override protected void fill(ImportRow r, ChargeItem f, boolean creating) {
            str(r, "unit", f::setUnit);
            str(r, "feeCategory", f::setFeeCategory);
            str(r, "insuranceClass", f::setInsuranceClass);
            num(r, "priceDecimals", f::setPriceDecimals);
            num(r, "qtyDecimals", f::setQtyDecimals);
            str(r, "remark", f::setRemark);
        }
    }

    @Component
    public static class ClinicalItemImporter extends CatalogImporter<ClinicalItem> {
        private final DeptService depts;
        public ClinicalItemImporter(ClinicalItemService s, DeptService depts) { super(s, ClinicalItem::new); this.depts = depts; }
        @Override public String code() { return "ITEM"; }
        @Override public int sortNo() { return 140; }
        @Override public String name(boolean en) { return en ? "Clinical Items" : "诊疗项目"; }
        @Override public String permission() { return "catalog:item:edit"; }
        @Override public List<String> notes(boolean en) {
            List<String> n = new ArrayList<>(super.notes(en));
            n.add(en ? "Charge components are imported separately with the Item Charge Components template."
                    : "收费组成用“诊疗项目收费组成”模板另行导入。");
            return n;
        }
        @Override protected List<ImportColumn> specific() {
            return List.of(
                    dict("category", "项目类别", "Item Category", "ITEM_CATEGORY").requiredForNew(),
                    options("requestType", "申请类型", "Request Type", REQUEST_TYPE).requiredForNew(),
                    options("execMode", "执行方式", "Execution Mode", EXEC_MODE).hint("留空默认固定执行科室", "Blank defaults to fixed executing dept"),
                    text("execDept", "执行科室", "Executing Dept", 100).hint("编码或名称；固定执行科室时必填", "Code or name; required for a fixed executing dept"),
                    text("unit", "计价单位", "Billing Unit", 20).requiredForNew(),
                    integer("qtyDecimals", "数量小数位", "Quantity Decimals"),
                    bool("forOutpatient", "门诊可用", "Outpatient").hint("新增时留空默认是", "Blank defaults to Y for new items"),
                    bool("forEmergency", "急诊可用", "Emergency").hint("新增时留空默认是", "Blank defaults to Y for new items"),
                    bool("forInpatient", "住院可用", "Inpatient").hint("新增时留空默认是", "Blank defaults to Y for new items"),
                    bool("forCheckup", "体检可用", "Check-up").hint("新增时留空默认否", "Blank defaults to N for new items"),
                    dict("specimen", "标本类型", "Specimen", "SPECIMEN"),
                    text("procedureCode", "手术操作编码", "Procedure Code", 16),
                    text("remark", "备注", "Remark", 300));
        }
        @Override protected void fill(ImportRow r, ClinicalItem f, boolean creating) {
            str(r, "category", f::setCategory);
            str(r, "requestType", f::setRequestType);
            str(r, "execMode", f::setExecMode);
            if (r.has("execDept")) f.setExecDeptId(r.str("execDept") == null ? null : depts.resolve(r.str("execDept")).getId());
            str(r, "unit", f::setUnit);
            num(r, "qtyDecimals", f::setQtyDecimals);
            flag(r, "forOutpatient", f::setForOutpatient, creating, 1);
            flag(r, "forEmergency", f::setForEmergency, creating, 1);
            flag(r, "forInpatient", f::setForInpatient, creating, 1);
            flag(r, "forCheckup", f::setForCheckup, creating, 0);
            str(r, "specimen", f::setSpecimen);
            str(r, "procedureCode", f::setProcedureCode);
            str(r, "remark", f::setRemark);
        }
    }

    @Component
    public static class DrugImporter extends CatalogImporter<Drug> {
        public DrugImporter(DrugService s) { super(s, Drug::new); }
        @Override public String code() { return "DRUG"; }
        @Override public int sortNo() { return 150; }
        @Override public String name(boolean en) { return en ? "Drugs" : "药品目录"; }
        @Override public String permission() { return "catalog:drug:edit"; }
        @Override protected String nameLabel(boolean en) { return en ? "Generic Name" : "通用名"; }
        @Override protected List<ImportColumn> specific() {
            return List.of(
                    text("tradeName", "商品名", "Trade Name", 200),
                    options("drugCategory", "药品类别", "Drug Category", DRUG_CATEGORY).requiredForNew(),
                    dict("dosageForm", "剂型", "Dosage Form", "DOSAGE_FORM"),
                    text("spec", "规格", "Specification", 100),
                    text("manufacturer", "生产厂家", "Manufacturer", 200),
                    text("approvalNo", "批准文号", "Approval No.", 100),
                    text("packUnit", "包装单位", "Package Unit", 20).requiredForNew().hint("如 盒", "e.g. box"),
                    decimal("packQty", "包装数量", "Units per Package").requiredForNew().hint("每包装含多少计价单位，如 1 盒 = 24 片 填 24", "Billing units per package, e.g. 24 tablets per box: 24"),
                    text("unit", "计价单位", "Billing Unit", 20).requiredForNew().hint("拆零发药的最小单位，如 片", "Smallest dispensing unit, e.g. tablet"),
                    decimal("dosePerUnit", "每单位剂量", "Dose per Unit"),
                    text("doseUnit", "剂量单位", "Dose Unit", 20),
                    integer("priceDecimals", "单价小数位", "Price Decimals").hint("0-4，留空默认 4", "0-4, blank defaults to 4"),
                    integer("qtyDecimals", "数量小数位", "Quantity Decimals"),
                    dict("defaultRoute", "默认用法", "Default Route", "ROUTE"),
                    text("defaultFrequency", "默认频次", "Default Frequency", 20).hint("频次编码，如 TID", "Frequency code, e.g. TID"),
                    decimal("defaultDose", "默认单次剂量", "Default Dose"),
                    decimal("maxSingleDose", "单次最大剂量", "Max Single Dose"),
                    decimal("maxDailyDose", "每日最大剂量", "Max Daily Dose"),
                    options("antibacterialLevel", "抗菌药物级别", "Antimicrobial Level", ANTIBACTERIAL).hint("留空默认非抗菌药物", "Blank defaults to not antimicrobial"),
                    bool("otc", "OTC", "OTC"),
                    bool("highAlert", "高危药品", "High Alert"),
                    bool("skinTest", "皮试", "Skin Test"),
                    dict("insuranceClass", "医保类别", "Insurance Class", "INSURANCE_CLASS"),
                    text("remark", "备注", "Remark", 300));
        }
        @Override protected void fill(ImportRow r, Drug f, boolean creating) {
            str(r, "tradeName", f::setTradeName);
            str(r, "drugCategory", f::setDrugCategory);
            str(r, "dosageForm", f::setDosageForm);
            str(r, "spec", f::setSpec);
            str(r, "manufacturer", f::setManufacturer);
            str(r, "approvalNo", f::setApprovalNo);
            str(r, "packUnit", f::setPackUnit);
            dec(r, "packQty", f::setPackQty);
            str(r, "unit", f::setUnit);
            dec(r, "dosePerUnit", f::setDosePerUnit);
            str(r, "doseUnit", f::setDoseUnit);
            num(r, "priceDecimals", f::setPriceDecimals);
            num(r, "qtyDecimals", f::setQtyDecimals);
            str(r, "defaultRoute", f::setDefaultRoute);
            str(r, "defaultFrequency", f::setDefaultFrequency);
            dec(r, "defaultDose", f::setDefaultDose);
            dec(r, "maxSingleDose", f::setMaxSingleDose);
            dec(r, "maxDailyDose", f::setMaxDailyDose);
            str(r, "antibacterialLevel", f::setAntibacterialLevel);
            flag(r, "otc", f::setOtc, creating, 0);
            flag(r, "highAlert", f::setHighAlert, creating, 0);
            flag(r, "skinTest", f::setSkinTest, creating, 0);
            str(r, "insuranceClass", f::setInsuranceClass);
            str(r, "remark", f::setRemark);
        }
    }

    @Component
    public static class MaterialImporter extends CatalogImporter<Material> {
        public MaterialImporter(MaterialService s) { super(s, Material::new); }
        @Override public String code() { return "MATERIAL"; }
        @Override public int sortNo() { return 160; }
        @Override public String name(boolean en) { return en ? "Consumables" : "耗材目录"; }
        @Override public String permission() { return "catalog:material:edit"; }
        @Override protected List<ImportColumn> specific() {
            return List.of(
                    text("spec", "规格型号", "Specification", 100),
                    text("manufacturer", "生产厂家", "Manufacturer", 200),
                    text("registrationNo", "注册证号", "Registration No.", 100),
                    text("packUnit", "包装单位", "Package Unit", 20).requiredForNew(),
                    decimal("packQty", "包装数量", "Units per Package").requiredForNew(),
                    text("unit", "计价单位", "Billing Unit", 20).requiredForNew(),
                    integer("priceDecimals", "单价小数位", "Price Decimals").hint("0-4，留空默认 4", "0-4, blank defaults to 4"),
                    integer("qtyDecimals", "数量小数位", "Quantity Decimals"),
                    bool("billable", "可单独收费", "Billable").hint("新增时留空默认是", "Blank defaults to Y for new items"),
                    dict("insuranceClass", "医保类别", "Insurance Class", "INSURANCE_CLASS"),
                    text("remark", "备注", "Remark", 300));
        }
        @Override protected void fill(ImportRow r, Material f, boolean creating) {
            str(r, "spec", f::setSpec);
            str(r, "manufacturer", f::setManufacturer);
            str(r, "registrationNo", f::setRegistrationNo);
            str(r, "packUnit", f::setPackUnit);
            dec(r, "packQty", f::setPackQty);
            str(r, "unit", f::setUnit);
            num(r, "priceDecimals", f::setPriceDecimals);
            num(r, "qtyDecimals", f::setQtyDecimals);
            flag(r, "billable", f::setBillable, creating, 1);
            str(r, "insuranceClass", f::setInsuranceClass);
            str(r, "remark", f::setRemark);
        }
    }

    // ---------------------------------------------------------------- 收费组成、编码映射、价格

    @Component
    public static class ItemChargeImporter implements ImportType {
        private final ClinicalItemService items;
        private final ItemChargeService charges;
        public ItemChargeImporter(ClinicalItemService items, ItemChargeService charges) { this.items = items; this.charges = charges; }
        @Override public String code() { return "ITEM_CHARGE"; }
        @Override public String group() { return "CATALOG"; }
        @Override public int sortNo() { return 145; }
        @Override public String name(boolean en) { return en ? "Item Charge Components" : "诊疗项目收费组成"; }
        @Override public String permission() { return "catalog:item:edit"; }
        @Override public List<String> notes(boolean en) {
            return en ? List.of("One row per charge component; an item may span several rows.",
                            "Each clinical item in the file has its charge components replaced by the rows in this file.")
                    : List.of("每行一个收费组成，一个诊疗项目可以有多行。",
                            "文件中出现的诊疗项目，其收费组成以本文件为准（原有组成被替换）。");
        }
        @Override public List<ImportColumn> columns() {
            return List.of(
                    text("itemCode", "诊疗项目编码", "Clinical Item Code", 16).required(),
                    options("chargeType", "组成类型", "Component Type", CHARGE_LINE_TYPE).required(),
                    text("chargeCode", "收费项目/耗材编码", "Charge Item / Consumable Code", 16).required(),
                    decimal("qty", "数量", "Quantity").required());
        }
        @SuppressWarnings("unchecked")
        @Override public Outcome apply(ImportRow r, Map<String, Object> state) {
            ClinicalItem item = items.requireByCode(r.str("itemCode"));
            List<ItemChargeService.ChargeLine> lines = (List<ItemChargeService.ChargeLine>)
                    state.computeIfAbsent("lines:" + item.getCode(), k -> new ArrayList<ItemChargeService.ChargeLine>());
            boolean first = lines.isEmpty();
            List<ItemChargeService.ChargeLine> next = new ArrayList<>(lines);
            next.add(new ItemChargeService.ChargeLine(r.str("chargeType"), r.str("chargeCode"), r.dec("qty")));
            charges.replace(item.getId(), next);
            lines.add(next.getLast());   // 成功后才计入，失败的行不影响同项目后续行
            return first ? Outcome.CREATED : Outcome.UPDATED;
        }
    }

    @Component
    public static class CodeMapImporter implements ImportType {
        private final CodeMapService maps;
        public CodeMapImporter(CodeMapService maps) { this.maps = maps; }
        @Override public String code() { return "CODE_MAP"; }
        @Override public String group() { return "CATALOG"; }
        @Override public int sortNo() { return 170; }
        @Override public String name(boolean en) { return en ? "Code Mappings" : "编码映射"; }
        @Override public String permission() { return "catalog:mapping:edit"; }
        @Override public List<String> notes(boolean en) {
            return en ? List.of("Maps internal codes to national / NHSA codes. A row matching an existing mapping (same entry, code system, version and external code) updates it.")
                    : List.of("把院内码对照到国家标准码、医保码。条目、编码体系、版本、外部编码都相同的视为同一映射，会被更新。");
        }
        @Override public List<ImportColumn> columns() {
            return List.of(
                    options("entityType", "条目类型", "Entry Type", MAP_ENTITY).required(),
                    text("internalCode", "院内编码", "Internal Code", 32).required(),
                    dict("codeSystem", "编码体系", "Code System", "CODE_SYSTEM").required(),
                    text("codeVersion", "版本", "Version", 20).required(),
                    text("externalCode", "外部编码", "External Code", 64).required(),
                    text("externalName", "外部名称", "External Name", 300),
                    options("relation", "对应关系", "Relationship", MAP_RELATION).hint("留空默认一致", "Blank defaults to equivalent"),
                    bool("needsReview", "需复核", "Needs Review"),
                    bool("isDefault", "默认", "Default"),
                    date("effectiveFrom", "生效日期", "Effective From"),
                    date("effectiveTo", "失效日期", "Effective To"),
                    text("remark", "备注", "Remark", 200));
        }
        @Override public Outcome apply(ImportRow r, Map<String, Object> state) {
            CodeMap existing = maps.list(r.str("entityType"), r.str("internalCode")).stream()
                    .filter(m -> m.getCodeSystem().equals(r.str("codeSystem")) && m.getCodeVersion().equals(r.str("codeVersion"))
                            && m.getExternalCode().equals(r.str("externalCode"))).findFirst().orElse(null);
            CodeMap f = new CodeMap();
            if (existing != null) {
                f.setExternalName(existing.getExternalName()); f.setRelation(existing.getRelation()); f.setNeedsReview(existing.getNeedsReview());
                f.setIsDefault(existing.getIsDefault()); f.setEffectiveFrom(existing.getEffectiveFrom()); f.setEffectiveTo(existing.getEffectiveTo());
                f.setRemark(existing.getRemark());
            }
            f.setEntityType(r.str("entityType"));
            f.setInternalCode(r.str("internalCode"));
            f.setCodeSystem(r.str("codeSystem"));
            f.setCodeVersion(r.str("codeVersion"));
            f.setExternalCode(r.str("externalCode"));
            str(r, "externalName", f::setExternalName);
            str(r, "relation", f::setRelation);
            if (r.has("needsReview")) f.setNeedsReview(r.flag("needsReview"));
            if (r.has("isDefault")) f.setIsDefault(r.flag("isDefault"));
            if (r.has("effectiveFrom")) f.setEffectiveFrom(r.date("effectiveFrom"));
            if (r.has("effectiveTo")) f.setEffectiveTo(r.date("effectiveTo"));
            str(r, "remark", f::setRemark);
            maps.save(existing == null ? null : existing.getId(), f);
            return existing == null ? Outcome.CREATED : Outcome.UPDATED;
        }
    }

    @Component
    public static class PriceImporter implements ImportType {
        private final PriceService prices;
        public PriceImporter(PriceService prices) { this.prices = prices; }
        @Override public String code() { return "PRICE"; }
        @Override public String group() { return "CATALOG"; }
        @Override public int sortNo() { return 180; }
        @Override public String name(boolean en) { return en ? "Price Changes" : "调价申请"; }
        @Override public String permission() { return "catalog:price:edit"; }
        @Override public List<String> notes(boolean en) {
            return en ? List.of("Each row becomes a pending price change; it takes effect only after someone else approves it (batch approval is available on the Prices page).",
                            "Leave the effective time blank (or give only today's date) to make the price effective when approved; a future date without a time means 00:00 of that day.",
                            "Drugs and consumables may give a package price (the unit price is derived by the split-pricing rule) or a unit price; charge items use the unit price.")
                    : List.of("每行生成一条待审批的调价申请，须由他人审批后才生效（价格管理页面可批量审批）。",
                            "生效时间留空（或只填今天的日期）表示审批通过即生效；只填以后的日期表示当天 0 点生效。",
                            "药品、耗材可填包装价（按拆零规则折算单价）或直接填单价；收费项目填单价。");
        }
        @Override public List<ImportColumn> columns() {
            return List.of(
                    options("itemType", "项目类型", "Item Type", PRICE_ITEM_TYPE).required(),
                    text("itemCode", "项目编码", "Item Code", 16).required(),
                    decimal("packPrice", "包装价", "Package Price").hint("药品/耗材，元", "Drugs / consumables, CNY"),
                    decimal("unitPrice", "单价", "Unit Price").hint("元/计价单位；填了包装价可不填", "CNY per billing unit; optional when a package price is given"),
                    decimal("insurancePrice", "医保支付标准", "Insurance Payment Standard").hint("元/计价单位", "CNY per billing unit"),
                    dateTime("effectiveFrom", "生效时间", "Effective From").hint("留空或只填今天日期：审批通过即生效", "Blank or today's date only: effective on approval"),
                    dateTime("effectiveTo", "失效时间", "Effective To").hint("留空表示长期有效", "Blank means open-ended"),
                    text("reason", "调价原因", "Reason", 300).required());
        }
        @Override public Outcome apply(ImportRow r, Map<String, Object> state) {
            LocalDateTime from = r.dateTime("effectiveFrom");
            // 只填今天的日期（0 点已过）：按"审批通过即生效"处理
            if (from != null && from.toLocalDate().equals(LocalDate.now()) && from.toLocalTime().equals(java.time.LocalTime.MIDNIGHT))
                from = null;
            prices.submit(new PriceService.SubmitForm(r.str("itemType"), r.str("itemCode"), r.dec("packPrice"), r.dec("unitPrice"),
                    r.dec("insurancePrice"), from, r.dateTime("effectiveTo"), r.str("reason")));
            return Outcome.CREATED;
        }
    }
}
