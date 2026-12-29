package com.his.asset;

import com.his.common.exception.BizException;
import com.his.imports.ImportColumn;
import com.his.imports.ImportRow;
import com.his.imports.ImportType;
import com.his.org.Dept;
import com.his.org.DeptService;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.his.imports.ImportColumn.*;

/** 设备卡片期初导入：每行一台设备，可带期初累计折旧（已提月数 + 已提金额 + 截至期间）。 */
@Component
public class AssetImporter implements ImportType {
    private final AssetService svc;
    private final DeptService depts;

    public AssetImporter(AssetService svc, DeptService depts) { this.svc = svc; this.depts = depts; }

    @Override public String code() { return "EQP_ASSET"; }
    @Override public String group() { return "ASSET"; }
    @Override public int sortNo() { return 500; }
    @Override public String name(boolean en) { return en ? "Equipment Cards (opening)" : "设备卡片期初"; }
    @Override public String permission() { return "asset:card:edit"; }
    @Override public List<String> notes(boolean en) {
        return en ? List.of("One row per unit. Leave Asset No. empty to number automatically; an existing Asset No. is rejected (import does not update cards).",
                        "Residual rate and useful life default to the category's values (life in months).",
                        "Opening depreciation: months already depreciated + accumulated amount + the period they run to (YYYY-MM, default last month). "
                                + "Monthly depreciation continues from the month after that period.",
                        "Using Dept Code empty = idle in the equipment store; otherwise the card is in use by that department.")
                : List.of("每行一台设备。资产编号留空自动编号；编号已存在的行报错（导入不更新已有卡片）。",
                        "残值率、使用月数不填时取设备类别的默认值。",
                        "期初折旧：已提月数 + 累计折旧金额 + 截至期间（YYYY-MM，默认上月），之后从该期间的下一个月继续计提。",
                        "使用科室编码留空为在库闲置；填了即为该科室在用。");
    }
    @Override public List<ImportColumn> columns() {
        return List.of(
                text("assetNo", "资产编号", "Asset No.", 20).hint("留空自动编号", "Empty = auto"),
                text("name", "设备名称", "Name", 100).required(),
                text("nameEn", "英文名称", "English Name", 200),
                text("categoryCode", "类别编码", "Category Code", 16).required().hint("如 EQ01", "e.g. EQ01"),
                text("model", "规格型号", "Model", 100),
                text("brand", "品牌/厂家", "Brand", 100),
                text("serialNo", "出厂编号", "Serial No.", 64),
                text("supplierName", "供应商", "Supplier", 100),
                date("purchaseDate", "购置日期", "Purchase Date"),
                date("startDate", "启用日期", "In-service Date").required(),
                decimal("originalValue", "原值", "Original Value").required(),
                decimal("residualRate", "残值率", "Residual Rate").hint("如 0.05", "e.g. 0.05"),
                integer("lifeMonths", "使用月数", "Useful Life (months)"),
                integer("initDepMonths", "已提月数", "Months Depreciated"),
                decimal("initDepAmount", "累计折旧", "Accumulated Depreciation"),
                text("initDepPeriod", "折旧截至期间", "Depreciated Through", 7).hint("YYYY-MM", "YYYY-MM"),
                text("deptCode", "使用科室编码", "Using Dept Code", 16),
                text("keeper", "保管人", "Keeper", 50),
                text("location", "存放地点", "Location", 100),
                date("warrantyUntil", "保修截止", "Warranty Until"),
                text("invoiceNo", "发票号", "Invoice No.", 50),
                text("remark", "备注", "Remark", 200));
    }
    @Override public Outcome apply(ImportRow r, Map<String, Object> state) {
        AssetEntities.Category c = svc.categoryByCode(r.str("categoryCode"));
        Long deptId = null;
        if (r.has("deptCode")) {
            Dept d = depts.findByCode(r.str("deptCode").trim());
            if (d == null) throw new BizException("asset.deptCodeNotFound", r.str("deptCode"));
            deptId = d.getId();
        }
        var f = new AssetService.CardForm(r.str("name"), r.str("nameEn"), c.getId(), r.str("model"), r.str("brand"), r.str("serialNo"),
                r.str("supplierName"), r.date("purchaseDate"), r.date("startDate"), r.str("invoiceNo"), r.date("warrantyUntil"), r.dec("originalValue"),
                r.dec("residualRate"), r.integer("lifeMonths"), deptId, r.str("keeper"), r.str("location"), r.str("remark"), 1);
        svc.importCard(f, r.str("assetNo"), r.integer("initDepMonths"), r.dec("initDepAmount"), r.str("initDepPeriod"));
        return Outcome.CREATED;
    }
}
