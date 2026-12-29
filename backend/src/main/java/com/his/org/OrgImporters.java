package com.his.org;

import com.his.common.exception.BizException;
import com.his.imports.ImportColumn;
import com.his.imports.ImportRow;
import com.his.imports.ImportType;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.his.imports.ImportColumn.*;

/** 机构人员的批量导入：科室病区、人员档案（系统管理员）。 */
public final class OrgImporters {
    private OrgImporters() {}

    @Component
    public static class DeptImporter implements ImportType {
        private final DeptService depts;
        public DeptImporter(DeptService depts) { this.depts = depts; }

        @Override public String code() { return "DEPT"; }
        @Override public String group() { return "ORG"; }
        @Override public int sortNo() { return 10; }
        @Override public String name(boolean en) { return en ? "Departments & Wards" : "科室病区"; }
        @Override public String permission() { return "org:dept"; }
        @Override public List<String> notes(boolean en) {
            return en ? List.of("Rows with an existing code update that unit (blank cells keep the current values); a blank code creates a new unit with an automatic code.",
                            "The parent unit can be given by code or name and must exist or appear in an earlier row.")
                    : List.of("编码已存在则更新该单元（空白单元格保持原值）；编码留空则新建并自动编号。",
                            "上级单元可填编码或名称，须已存在或在本表更靠前的行中。");
        }
        @Override public List<ImportColumn> columns() {
            return List.of(
                    text("code", "编码", "Code", 32).hint("留空自动编号", "Leave blank for an automatic code"),
                    text("name", "名称", "Name", 100).requiredForNew(),
                    text("nameEn", "英文名称", "English Name", 200),
                    options("deptCategory", "科室分类", "Category", opt("CLINICAL", "临床", "Clinical"), opt("MEDTECH", "医技", "Medical technology"),
                            opt("ADMIN", "行政", "Administration"), opt("LOGISTICS", "后勤", "Logistics")).requiredForNew(),
                    options("unitType", "单元类型", "Unit Type", opt("DEPT", "科室", "Department"), opt("WARD", "病区", "Ward"),
                            opt("PHARMACY", "药房", "Pharmacy"), opt("WAREHOUSE", "库房", "Warehouse"), opt("CASHIER", "收费点", "Cashier point"),
                            opt("EXEC", "执行科室", "Executing department")).requiredForNew(),
                    text("parent", "上级单元", "Parent Unit", 100).hint("编码或名称", "Code or name"),
                    bool("outpatient", "开展门诊", "Outpatient"),
                    bool("inpatient", "开展住院", "Inpatient"),
                    text("location", "位置", "Location", 100),
                    text("phone", "电话", "Phone", 50),
                    integer("sortNo", "排序号", "Sort No."),
                    bool("status", "是否启用", "Active"));
        }
        @Override public Outcome apply(ImportRow r, Map<String, Object> state) {
            Dept existing = r.str("code") == null ? null : depts.findByCode(r.str("code"));
            Dept f = new Dept();
            if (existing == null) requireForNew(r);
            else {
                f.setName(existing.getName()); f.setDeptCategory(existing.getDeptCategory()); f.setUnitType(existing.getUnitType()); f.setNameEn(existing.getNameEn());
                f.setParentId(existing.getParentId()); f.setOutpatient(existing.getOutpatient()); f.setInpatient(existing.getInpatient());
                f.setLocation(existing.getLocation()); f.setPhone(existing.getPhone()); f.setSortNo(existing.getSortNo());
            }
            f.setCode(r.str("code"));
            if (r.has("name")) f.setName(r.str("name"));
            if (r.has("nameEn")) f.setNameEn(r.str("nameEn"));
            if (r.has("deptCategory")) f.setDeptCategory(r.str("deptCategory"));
            if (r.has("unitType")) f.setUnitType(r.str("unitType"));
            if (r.has("parent")) f.setParentId(r.str("parent") == null ? null : depts.resolve(r.str("parent")).getId());
            if (r.has("outpatient")) f.setOutpatient(r.flag("outpatient"));
            if (r.has("inpatient")) f.setInpatient(r.flag("inpatient"));
            if (r.has("location")) f.setLocation(r.str("location"));
            if (r.has("phone")) f.setPhone(r.str("phone"));
            if (r.has("sortNo")) f.setSortNo(r.integer("sortNo"));
            Dept saved = depts.save(existing == null ? null : existing.getId(), f);
            if (r.flag("status") != null && !r.flag("status").equals(saved.getStatus())) depts.setStatus(saved.getId(), r.flag("status"));
            return existing == null ? Outcome.CREATED : Outcome.UPDATED;
        }
    }

    @Component
    public static class StaffImporter implements ImportType {
        private final StaffService staff;
        private final DeptService depts;
        public StaffImporter(StaffService staff, DeptService depts) { this.staff = staff; this.depts = depts; }

        @Override public String code() { return "STAFF"; }
        @Override public String group() { return "ORG"; }
        @Override public int sortNo() { return 20; }
        @Override public String name(boolean en) { return en ? "Staff" : "人员档案"; }
        @Override public String permission() { return "org:staff"; }
        @Override public List<String> notes(boolean en) {
            return en ? List.of("Import only adds new staff; staff numbers are assigned automatically. Edit existing staff on the Staff page.",
                            "Duplicates are checked by ID number; without an ID number, the same name in the same department counts as a duplicate.",
                            "Doctors, nurses and pharmacists need a practice license number and expiry date before they can prescribe or execute orders.",
                            "Accounts are not created by import; create them in Accounts.")
                    : List.of("导入只新增人员，工号自动生成；已有人员请在人员档案页面修改。",
                            "按身份证号查重；未填身份证号时，同一科室同名视为重复。",
                            "医生、护士、药师须填写执业证书编号和有效期，否则不能开立或执行医嘱。",
                            "导入不创建登录账号，请在账号管理中开通。");
        }
        @Override public List<ImportColumn> columns() {
            return List.of(
                    text("name", "姓名", "Name", 50).required(),
                    text("nameEn", "英文名", "English Name", 100),
                    dict("genderCode", "性别", "Sex", "GENDER"),
                    date("birthDate", "出生日期", "Date of Birth"),
                    text("dept", "所属科室", "Department", 100).required().hint("编码或名称", "Code or name"),
                    options("staffType", "人员类型", "Staff Type", opt("DOCTOR", "医生", "Doctor"), opt("NURSE", "护士", "Nurse"),
                            opt("PHARMACIST", "药师", "Pharmacist"), opt("TECHNICIAN", "技师", "Technologist"), opt("CASHIER", "收费员", "Cashier"),
                            opt("ADMIN", "行政", "Administration"), opt("OTHER", "其他", "Other")).required(),
                    dict("titleCode", "职称", "Professional Title", "TITLE"),
                    text("licenseNo", "执业证书编号", "License No.", 50),
                    date("licenseExpiry", "执业证书有效期", "License Expiry"),
                    text("idNo", "身份证号", "ID No.", 18).hint("加密保存", "Stored encrypted"),
                    text("phone", "手机号", "Mobile", 20).hint("加密保存", "Stored encrypted"),
                    date("entryDate", "入职日期", "Entry Date"));
        }
        @Override public Outcome apply(ImportRow r, Map<String, Object> state) {
            Dept dept = depts.resolve(r.str("dept"));
            if (r.str("idNo") != null) {
                if (staff.existsByIdNo(r.str("idNo"))) throw new BizException("import.staffIdNoExists");
            } else if (staff.existsByNameInDept(r.str("name"), dept.getId())) {
                throw new BizException("import.staffNameExists", r.str("name"), dept.getName());
            }
            staff.save(null, new StaffService.StaffForm(r.str("name"), r.str("nameEn"), r.str("genderCode"), r.date("birthDate"),
                    dept.getId(), r.str("staffType"), r.str("titleCode"), r.str("licenseNo"), r.date("licenseExpiry"),
                    r.str("idNo"), r.str("phone"), r.date("entryDate")));
            return Outcome.CREATED;
        }
    }
}
