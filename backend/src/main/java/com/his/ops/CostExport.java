package com.his.ops;

import com.his.common.report.Xlsx;
import com.his.ops.CostService.ItemVO;
import com.his.ops.CostService.Report;
import com.his.ops.CostService.UnitLine;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 成本核算导出 Excel：直接成本、临床科室全成本、手工录入明细。 */
@Component
public class CostExport {
    private final OpsNames names;

    public CostExport(OpsNames names) { this.names = names; }

    private String t(String key, Object... args) { return names.label(key, args); }

    public byte[] report(Report r) {
        Xlsx x = new Xlsx();
        List<String> cats = r.categories();
        // 直接成本
        List<String> heads = new ArrayList<>(List.of(t("ops.c.f.cls"), t("ops.c.f.dept"), t("ops.c.f.headcount")));
        cats.forEach(c -> heads.add(t("ops.c.cat." + c)));
        heads.add(t("ops.c.f.directTotal"));
        List<Integer> widths = new ArrayList<>(List.of(10, 18, 8));
        cats.forEach(c -> widths.add(14));
        widths.add(16);
        List<List<Object>> rows = new ArrayList<>();
        for (UnitLine u : r.units()) {
            if (u.directTotal().signum() == 0 && !"CLINICAL".equals(u.cls())) continue;
            List<Object> row = new ArrayList<>(List.of(t("ops.c.cls." + u.cls()), unitName(u), u.headcount()));
            cats.forEach(c -> row.add(u.direct().get(c)));
            row.add(u.directTotal());
            rows.add(row);
        }
        List<Object> total = new ArrayList<>(List.of(t("ops.f.total"), "", ""));
        cats.forEach(c -> total.add(r.directByCategory().get(c)));
        total.add(r.directTotal());
        x.add(Xlsx.table(t("ops.c.x.directSheet"), t("ops.c.x.directTitle", r.period()), heads, widths, rows, total));
        // 全成本
        List<String> fh = new ArrayList<>(List.of(t("ops.c.f.dept"), t("ops.c.f.directTotal"), t("ops.c.f.fromAdmin"), t("ops.c.f.fromLogistics"),
                t("ops.c.f.fromMedtech")));
        cats.forEach(c -> fh.add(t("ops.c.cat." + c)));
        fh.addAll(List.of(t("ops.c.f.fullTotal"), t("ops.c.f.revenue"), t("ops.c.f.balance"), t("ops.c.f.costRate")));
        List<Integer> fw = new ArrayList<>(List.of(18, 14, 14, 14, 14));
        cats.forEach(c -> fw.add(14));
        fw.addAll(List.of(16, 16, 16, 10));
        List<List<Object>> fr = new ArrayList<>();
        BigDecimal sd = BigDecimal.ZERO, sa = BigDecimal.ZERO, sl = BigDecimal.ZERO, sm = BigDecimal.ZERO, sb = BigDecimal.ZERO;
        List<BigDecimal> sc = new ArrayList<>(cats.stream().map(c -> BigDecimal.ZERO).toList());
        for (UnitLine u : r.units()) {
            if (!"CLINICAL".equals(u.cls())) continue;
            List<Object> row = new ArrayList<>(List.of(unitName(u), u.directTotal(), u.fromAdmin(), u.fromLogistics(), u.fromMedtech()));
            for (int i = 0; i < cats.size(); i++) { row.add(u.full().get(cats.get(i))); sc.set(i, sc.get(i).add(u.full().get(cats.get(i)))); }
            row.addAll(List.of(u.fullTotal(), u.revenue(), u.balance(), new Xlsx.Pct(u.costRate())));
            fr.add(row);
            sd = sd.add(u.directTotal()); sa = sa.add(u.fromAdmin()); sl = sl.add(u.fromLogistics()); sm = sm.add(u.fromMedtech()); sb = sb.add(u.balance());
        }
        List<Object> ft = new ArrayList<>(List.of(t("ops.f.total"), sd, sa, sl, sm));
        ft.addAll(sc);
        ft.addAll(List.of(r.clinicalFullTotal(), r.clinicalRevenue(), sb,
                new Xlsx.Pct(r.clinicalRevenue().signum() > 0 ? r.clinicalFullTotal().divide(r.clinicalRevenue(), 4, java.math.RoundingMode.HALF_UP) : null)));
        x.add(Xlsx.table(t("ops.c.x.fullSheet"), t("ops.c.x.fullTitle", r.period(), r.unallocated()), fh, fw, fr, ft));
        // 手工录入
        List<List<Object>> mr = new ArrayList<>();
        for (ItemVO i : r.manual())
            mr.add(List.of(OpsNames.pick(i.deptName(), i.deptNameEn()), t("ops.c.cat." + i.category()), i.amount(), i.remark() == null ? "" : i.remark()));
        x.add(Xlsx.table(t("ops.c.x.manualSheet"), t("ops.c.x.manualTitle", r.period()),
                List.of(t("ops.c.f.dept"), t("ops.c.f.category"), t("ops.c.f.amount"), t("ops.c.f.remark")), List.of(18, 18, 14, 40), mr,
                List.of(t("ops.f.total"), "", r.manual().stream().map(ItemVO::amount).reduce(BigDecimal.ZERO, BigDecimal::add), "")));
        return x.bytes();
    }

    private String unitName(UnitLine u) {
        String n = OpsNames.pick(u.name(), u.nameEn());
        return n == null ? String.valueOf(u.deptId()) : n;
    }
}
