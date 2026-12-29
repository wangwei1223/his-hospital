package com.his.ops;

import com.his.common.report.Xlsx;
import com.his.ops.PerfService.*;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 绩效导出 Excel：科室绩效、医生绩效、调整明细、规则（快照）。 */
@Component
public class PerfExport {
    private final OpsNames names;

    public PerfExport(OpsNames names) { this.names = names; }

    private String t(String key, Object... args) { return names.label(key, args); }

    private String colName(Col c) { return OpsNames.pick(c.name(), c.nameEn()); }

    public byte[] sheet(Sheet s) {
        Xlsx x = new Xlsx();
        // 科室绩效：每条规则两列（指标值、金额）
        List<String> h = new ArrayList<>(List.of(t("ops.c.f.cls"), t("ops.c.f.dept")));
        List<Integer> w = new ArrayList<>(List.of(10, 16));
        for (Col c : s.deptCols()) { h.add(colName(c) + " · " + t("ops.p.f.base")); h.add(colName(c) + " · " + t("ops.c.f.amount")); w.add(12); w.add(12); }
        h.addAll(List.of(t("ops.p.f.subtotal"), t("ops.p.f.score"), t("ops.p.f.scored"), t("ops.p.f.adjust"), t("ops.p.f.deptTotal"),
                t("ops.p.f.personal"), t("ops.p.f.total")));
        w.addAll(List.of(12, 10, 12, 12, 14, 14, 14));
        List<List<Object>> rows = new ArrayList<>();
        for (DeptRow d : s.depts()) {
            List<Object> r = new ArrayList<>(List.of(t("ops.c.cls." + d.cls()), OpsNames.pick(d.name(), d.nameEn())));
            for (Col c : s.deptCols()) {
                Cell cell = d.cells().get(String.valueOf(c.ruleId()));
                r.add(cell == null ? "" : cell.base()); r.add(cell == null ? "" : cell.amount());
            }
            r.addAll(List.of(d.subtotal(), d.score(), d.scored(), d.adjust(), d.deptTotal(), d.personal(), d.total()));
            rows.add(r);
        }
        List<Object> tot = new ArrayList<>(List.of(t("ops.f.total"), ""));
        for (Col c : s.deptCols()) { tot.add(""); tot.add(s.depts().stream().map(d -> amt(d.cells().get(String.valueOf(c.ruleId())))).reduce(BigDecimal.ZERO, BigDecimal::add)); }
        tot.addAll(List.of(s.depts().stream().map(DeptRow::subtotal).reduce(BigDecimal.ZERO, BigDecimal::add), "",
                s.depts().stream().map(DeptRow::scored).reduce(BigDecimal.ZERO, BigDecimal::add),
                s.depts().stream().map(DeptRow::adjust).reduce(BigDecimal.ZERO, BigDecimal::add), s.deptTotal(), s.personalTotal(), s.total()));
        x.add(Xlsx.table(t("ops.p.x.deptSheet"), t("ops.p.x.deptTitle", s.period()), h, w, rows, tot));
        // 医生绩效
        List<String> sh = new ArrayList<>(List.of(t("ops.dim.DOCTOR"), t("ops.c.f.dept")));
        List<Integer> sw = new ArrayList<>(List.of(12, 16));
        for (Col c : s.staffCols()) { sh.add(colName(c) + " · " + t("ops.p.f.base")); sh.add(colName(c) + " · " + t("ops.c.f.amount")); sw.add(12); sw.add(12); }
        sh.addAll(List.of(t("ops.p.f.subtotal"), t("ops.p.f.adjust"), t("ops.p.f.total")));
        sw.addAll(List.of(12, 12, 14));
        List<List<Object>> srows = new ArrayList<>();
        for (StaffRow r : s.staff()) {
            List<Object> row = new ArrayList<>(List.of(OpsNames.pick(r.name(), r.nameEn()), OpsNames.pick(r.deptName(), r.deptNameEn())));
            for (Col c : s.staffCols()) {
                Cell cell = r.cells().get(String.valueOf(c.ruleId()));
                row.add(cell == null ? "" : cell.base()); row.add(cell == null ? "" : cell.amount());
            }
            row.addAll(List.of(r.subtotal(), r.adjust(), r.total()));
            srows.add(row);
        }
        x.add(Xlsx.table(t("ops.p.x.staffSheet"), t("ops.p.x.staffTitle", s.period()), sh, sw, srows, null));
        // 调整明细
        List<List<Object>> arows = new ArrayList<>();
        for (AdjustVO a : s.adjusts())
            arows.add(List.of(t("ops.p.kind." + a.kind()), OpsNames.pick(a.deptName(), a.deptNameEn()),
                    a.staffId() == null ? "" : OpsNames.pick(a.staffName(), a.staffNameEn()), a.value(), a.reason() == null ? "" : a.reason()));
        x.add(Xlsx.table(t("ops.p.x.adjustSheet"), t("ops.p.x.adjustTitle", s.period()),
                List.of(t("ops.p.f.kind"), t("ops.c.f.dept"), t("ops.dim.DOCTOR"), t("ops.p.f.value"), t("ops.p.f.reason")), List.of(14, 16, 12, 12, 40), arows, null));
        // 规则
        List<List<Object>> rr = new ArrayList<>();
        for (Col c : concat(s.deptCols(), s.staffCols()))
            rr.add(List.of(c.code(), colName(c), t("ops.p.ind." + c.indicator()), t("ops.p.target." + c.target()), c.rate(),
                    t(c.percent() ? "ops.p.unit.pct" : "ops.p.unit." + c.indicator())));
        x.add(Xlsx.table(t("ops.p.x.ruleSheet"), t("ops.p.x.ruleTitle", s.period()),
                List.of(t("ops.p.f.code"), t("ops.p.f.rule"), t("ops.p.f.indicator"), t("ops.p.f.target"), t("ops.p.f.rate"), t("ops.p.f.unit")),
                List.of(8, 20, 20, 10, 10, 14), rr, null));
        return x.bytes();
    }

    private static BigDecimal amt(Cell c) { return c == null ? BigDecimal.ZERO : c.amount(); }
    private static List<Col> concat(List<Col> a, List<Col> b) { List<Col> r = new ArrayList<>(a); r.addAll(b); return r; }
}
