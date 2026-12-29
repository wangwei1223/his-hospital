package com.his.ops;

import com.his.common.report.Xlsx;
import com.his.ops.BizReportService.*;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** 经营报表导出 Excel：指标对比、趋势、收入构成、门诊科室、医生、病区。 */
@Component
public class BizReportExport {
    private final OpsNames names;

    public BizReportExport(OpsNames names) { this.names = names; }

    private String t(String key, Object... args) { return names.label(key, args); }

    private record K(String key, Function<Kpis, Object> v, boolean pct) {}

    private static final List<K> KPIS = List.of(
            new K("opVisits", Kpis::opVisits, false), new K("emergencyVisits", Kpis::emergencyVisits, false),
            new K("bookedRate", Kpis::bookedRate, true), new K("seen", Kpis::seen, false), new K("cancelled", Kpis::cancelled, false),
            new K("opPerVisit", Kpis::opPerVisit, false),
            new K("admissions", Kpis::admissions, false), new K("discharges", Kpis::discharges, false), new K("inHospital", Kpis::inHospital, false),
            new K("openBeds", Kpis::openBeds, false), new K("occupiedBedDays", Kpis::occupiedBedDays, false), new K("openBedDays", Kpis::openBedDays, false),
            new K("bedUsage", Kpis::bedUsage, true), new K("alos", Kpis::alos, false), new K("turnover", Kpis::turnover, false),
            new K("ipPerDischarge", Kpis::ipPerDischarge, false), new K("ipDrugPerDischarge", Kpis::ipDrugPerDischarge, false),
            new K("netIncome", Kpis::netIncome, false), new K("opNet", Kpis::opNet, false), new K("ipNet", Kpis::ipNet, false),
            new K("drugRatio", Kpis::drugRatio, true), new K("materialRatio", Kpis::materialRatio, true), new K("examRatio", Kpis::examRatio, true),
            new K("serviceRatio", Kpis::serviceRatio, true), new K("insuranceShare", Kpis::insuranceShare, true));

    public byte[] overview(Overview o) {
        Xlsx x = new Xlsx();
        List<List<Object>> rows = new ArrayList<>();
        for (K k : KPIS) {
            Object c = k.v().apply(o.kpis()), p = k.v().apply(o.prev());
            rows.add(List.of(t("ops.k." + k.key()), cell(c, k.pct()), cell(p, k.pct()), k.pct() ? pp(c, p) : change(c, p)));
        }
        x.add(Xlsx.table(t("ops.x.kpiSheet"), t("ops.x.kpiTitle", o.from(), o.to(), o.prevFrom(), o.prevTo()),
                List.of(t("ops.f.kpi"), t("ops.f.current"), t("ops.f.previous"), t("ops.f.change")), List.of(26, 16, 16, 12), rows, null));
        List<List<Object>> tr = new ArrayList<>();
        for (TrendPoint p : o.trend()) tr.add(List.of(p.label(), p.opVisits(), p.emergencyVisits(), p.admissions(), p.discharges(), p.bedDays(), p.net()));
        x.add(Xlsx.table(t("ops.x.trendSheet"), t("ops.x.trendTitle", o.from(), o.to()),
                List.of(t("DAY".equals(o.granularity()) ? "ops.f.date" : "ops.f.month"), t("ops.k.opVisits"), t("ops.k.emergencyVisits"),
                        t("ops.k.admissions"), t("ops.k.discharges"), t("ops.k.occupiedBedDays"), t("ops.k.netIncome")),
                List.of(12, 12, 12, 12, 12, 14, 16), tr, null));
        List<List<Object>> cr = new ArrayList<>();
        for (Composition c : o.composition()) cr.add(List.of(t("ops.group." + c.key()), c.op(), c.ip(), c.amount(), new Xlsx.Pct(c.share())));
        x.add(Xlsx.table(t("ops.x.compSheet"), t("ops.x.compTitle", o.from(), o.to()),
                List.of(t("ops.f.group"), t("ops.f.op"), t("ops.f.ip"), t("ops.f.net"), t("ops.f.share")), List.of(16, 14, 14, 14, 10), cr, null));
        List<List<Object>> dr = new ArrayList<>();
        for (OpdDeptLine l : o.opDepts())
            dr.add(List.of(OpsNames.pick(l.name(), l.nameEn()), l.visits(), l.emergency(), l.booked(), l.seen(), l.cancelled(), l.net(), num(l.perVisit()),
                    new Xlsx.Pct(l.share())));
        x.add(Xlsx.table(t("ops.x.opdSheet"), t("ops.x.opdTitle", o.from(), o.to()),
                List.of(t("ops.dim.ORDER_DEPT"), t("ops.k.opVisits"), t("ops.k.emergencyVisits"), t("ops.f.booked"), t("ops.k.seen"), t("ops.k.cancelled"),
                        t("ops.k.opNet"), t("ops.k.opPerVisit"), t("ops.f.share")), List.of(16, 10, 10, 10, 10, 10, 14, 12, 10), dr, null));
        List<List<Object>> doc = new ArrayList<>();
        for (DoctorLine l : o.doctors())
            doc.add(List.of(OpsNames.pick(l.name(), l.nameEn()), OpsNames.pick(l.deptName(), l.deptNameEn()), l.visits(), l.seen(), l.net(), num(l.perVisit())));
        x.add(Xlsx.table(t("ops.x.doctorSheet"), t("ops.x.doctorTitle", o.from(), o.to()),
                List.of(t("ops.dim.DOCTOR"), t("ops.f.dept"), t("ops.k.opVisits"), t("ops.k.seen"), t("ops.k.opNet"), t("ops.k.opPerVisit")),
                List.of(12, 14, 10, 10, 14, 12), doc, null));
        List<List<Object>> wr = new ArrayList<>();
        for (WardLine l : o.wards())
            wr.add(List.of(OpsNames.pick(l.name(), l.nameEn()), l.beds(), l.admissions(), l.discharges(), l.inHospital(), l.occupiedBedDays(), l.openBedDays(),
                    new Xlsx.Pct(l.usage()), num(l.alos()), num(l.turnover())));
        x.add(Xlsx.table(t("ops.x.wardSheet"), t("ops.x.wardTitle", o.from(), o.to()),
                List.of(t("ops.f.ward"), t("ops.k.openBeds"), t("ops.k.admissions"), t("ops.k.discharges"), t("ops.k.inHospital"), t("ops.k.occupiedBedDays"),
                        t("ops.k.openBedDays"), t("ops.k.bedUsage"), t("ops.k.alos"), t("ops.k.turnover")), List.of(14, 10, 10, 10, 10, 12, 12, 10, 12, 12), wr, null));
        return x.bytes();
    }

    private static Object cell(Object v, boolean pct) {
        if (v == null) return "";
        if (pct) return new Xlsx.Pct((BigDecimal) v);
        return v;
    }

    private static Object num(BigDecimal b) { return b == null ? "" : b; }

    /** 比率类指标的环比：百分点差。 */
    private String pp(Object c, Object p) {
        BigDecimal a = dec(c), b = dec(p);
        if (a == null || b == null) return "";
        BigDecimal d = a.subtract(b).movePointRight(2).setScale(2, java.math.RoundingMode.HALF_UP);
        return t("ops.x.pp", (d.signum() > 0 ? "+" : "") + d.toPlainString());
    }

    /** 数量、金额类指标的环比：本期 ÷ 上期 − 1。 */
    private static Object change(Object c, Object p) {
        BigDecimal a = dec(c), b = dec(p);
        if (a == null || b == null || b.signum() == 0) return "";
        return new Xlsx.Pct(a.subtract(b).divide(b.abs(), 4, java.math.RoundingMode.HALF_UP));
    }

    private static BigDecimal dec(Object o) {
        if (o instanceof BigDecimal b) return b;
        if (o instanceof Number n) return BigDecimal.valueOf(n.longValue());
        return null;
    }
}
