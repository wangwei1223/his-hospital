package com.his.pharmacy;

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

/** 药房入库导入：每行一笔入库，记库存流水（导入入库）。 */
@Component
public class StockImporter implements ImportType {
    private final StockService stock;
    private final DeptService depts;

    public StockImporter(StockService stock, DeptService depts) { this.stock = stock; this.depts = depts; }

    @Override public String code() { return "PHARMACY_STOCK_IN"; }
    @Override public String group() { return "PHARMACY"; }
    @Override public int sortNo() { return 300; }
    @Override public String name(boolean en) { return en ? "Pharmacy Stock-in" : "药房入库"; }
    @Override public String permission() { return "pharmacy:stock:in"; }
    @Override public List<String> notes(boolean en) {
        return en ? List.of("One row per stock-in entry; quantities are added to the pharmacy's current stock.",
                        "Unit: base = smallest unit (tablet, g…); pack = packing unit (box, bottle…), converted by the drug's pack quantity.",
                        "Use stocktaking, not import, to correct stock levels.")
                : List.of("每行一笔入库，数量累加到药房现有库存。",
                        "单位：最小单位（片、粒、g 等）/ 包装单位（盒、瓶等，按药品的包装数量换算）。",
                        "库存数不对请用盘点调整，不要用导入。");
    }
    @Override public List<ImportColumn> columns() {
        return List.of(
                text("pharmacyCode", "药房编码", "Pharmacy Code", 16).required().hint("如 P0400", "e.g. P0400"),
                text("drugCode", "药品编码", "Drug Code", 16).required(),
                decimal("qty", "数量", "Quantity").required(),
                options("unitType", "单位", "Unit", opt("BASE", "最小单位", "Base unit"), opt("PACK", "包装单位", "Pack unit")),
                text("location", "货位", "Location", 30),
                text("remark", "备注", "Remark", 200));
    }
    @Override public Outcome apply(ImportRow r, Map<String, Object> state) {
        Dept d = depts.findByCode(r.str("pharmacyCode").trim());
        if (d == null) throw BizException.notFound("dept");
        stock.importIn(d.getId(), r.str("drugCode").trim(), r.dec("qty"), r.has("unitType") ? r.str("unitType") : "BASE",
                r.str("location"), r.str("remark"));
        return Outcome.CREATED;
    }
}
