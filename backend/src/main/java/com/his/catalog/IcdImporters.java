package com.his.catalog;

import com.his.imports.ImportColumn;
import com.his.imports.ImportRow;
import com.his.imports.ImportType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.his.imports.ImportColumn.*;

/**
 * ICD 编码库导入：病案室拿到国家临床版官方 Excel 后，把表头改成（或保留）编码、名称即可导入。
 * 版本列留空时导入当前使用的版本；同一版本中编码已存在则更新。官方库约 3 万条，单个文件放宽到 5 万行。
 */
public final class IcdImporters {
    private IcdImporters() {}

    static final ImportColumn.Option[] GENDER = {opt("1", "男", "Male"), opt("2", "女", "Female")};

    abstract static class IcdImporter implements ImportType {
        protected final IcdService svc;
        IcdImporter(IcdService svc) { this.svc = svc; }
        abstract String system();

        @Override public String group() { return "CATALOG"; }
        @Override public String permission() { return "catalog:icd:edit"; }
        @Override public int maxRows() { return 50_000; }

        @Override public List<ImportColumn> columns() {
            List<ImportColumn> c = new ArrayList<>();
            c.add(text("version", "版本", "Version", 20).hint("留空导入当前版本 " + svc.currentVersion(system()),
                    "Blank imports into the current version " + svc.currentVersion(system())));
            c.add(text("code", "编码", "Code", 32).required());
            c.add(text("name", "名称", "Name", 300).requiredForNew());
            c.add(options("genderLimit", "仅限性别", "Gender Restriction", GENDER).hint("留空不限", "Blank: no restriction"));
            c.addAll(specific());
            c.add(bool("status", "是否启用", "Active"));
            return c;
        }
        List<ImportColumn> specific() { return List.of(); }

        @Override public List<String> notes(boolean en) {
            return en ? List.of("Rows whose code already exists in that version update the entry; blank cells keep the current values.",
                            "Up to 50,000 rows per file, so the official China Clinical Edition library can be imported in one or a few files.",
                            "Switch the version used for front sheet coding in System Parameters (emr.icdDiagVersion / emr.icdOpVersion).")
                    : List.of("同一版本中编码已存在的行会更新该条目；空白单元格保持原值。",
                            "每个文件最多 5 万行，国家临床版官方库可一次或分几次导入。",
                            "病案首页使用哪个版本在系统参数中切换（emr.icdDiagVersion / emr.icdOpVersion）。");
        }

        @Override @SuppressWarnings("unchecked")
        public Outcome apply(ImportRow r, Map<String, Object> state) {
            String version = r.str("version") == null ? svc.currentVersion(system()) : r.str("version").trim();
            Map<String, Long> index = (Map<String, Long>) state.computeIfAbsent("icd:" + version, k -> svc.codeIndex(system(), version));
            String code = r.str("code").trim();
            if (!index.containsKey(code)) requireForNew(r);
            boolean created = svc.upsert(index, system(), version, code, r.str("name"), r.str("genderLimit"),
                    r.str("opType"), r.has("opLevel") ? r.integer("opLevel") : null, r.flag("status"),
                    r.has("genderLimit"), r.has("opType"), r.has("opLevel"));
            return created ? Outcome.CREATED : Outcome.UPDATED;
        }
    }

    @Component
    public static class DiagImporter extends IcdImporter {
        public DiagImporter(IcdService s) { super(s); }
        @Override String system() { return Icd.DIAG; }
        @Override public String code() { return "ICD10_CN"; }
        @Override public int sortNo() { return 112; }
        @Override public String name(boolean en) { return en ? "ICD-10 China Clinical Edition (diagnosis codes)" : "ICD-10 国家临床版（疾病编码库）"; }
    }

    @Component
    public static class OpImporter extends IcdImporter {
        public OpImporter(IcdService s) { super(s); }
        @Override String system() { return Icd.OP; }
        @Override public String code() { return "ICD9CM3_CN"; }
        @Override public int sortNo() { return 122; }
        @Override public String name(boolean en) { return en ? "ICD-9-CM-3 China Clinical Edition (procedure codes)" : "ICD-9-CM-3 国家临床版（手术操作编码库）"; }
        @Override List<ImportColumn> specific() {
            return List.of(options("opType", "操作类型", "Operation Type", CatalogImporters.OP_TYPE),
                    integer("opLevel", "手术分级", "Surgery Level").hint("1-4", "1-4"));
        }
    }
}
