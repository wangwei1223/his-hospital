package com.his.ops;

import com.his.billing.BillingStatsService.CloseCheck;
import com.his.billing.BillingStatsService.Unclosed;
import com.his.common.report.Xlsx;
import com.his.ops.FinanceReportService.*;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 财务核算报表导出 Excel。 */
@Component
public class FinanceExport {
    private final OpsNames names;

    public FinanceExport(OpsNames names) { this.names = names; }

    private String t(String key, Object... args) { return names.label(key, args); }

    public byte[] income(IncomeReport r) {
        boolean item = "ITEM".equals(r.dim());
        List<String> heads = new ArrayList<>(List.of(t("ops.dim." + r.dim()), t("ops.f.op"), t("ops.f.ip"), t("ops.f.amount"), t("ops.f.discount"),
                t("ops.f.net"), t("ops.f.share")));
        List<Integer> widths = new ArrayList<>(List.of(item ? 30 : 22, 14, 14, 14, 12, 14, 10));
        if (item) { heads.add(1, t("ops.f.qty")); widths.add(1, 10); }
        List<List<Object>> rows = new ArrayList<>();
        for (Line l : r.rows()) {
            List<Object> row = new ArrayList<>(List.of(OpsNames.pick(l.name(), l.nameEn()), l.op(), l.ip(), l.amount(), l.discount(), l.net(),
                    new Xlsx.Pct(l.share())));
            if (item) row.add(1, l.qty());
            rows.add(row);
        }
        Line tl = r.total();
        List<Object> total = new ArrayList<>(List.of(t("ops.f.total"), tl.op(), tl.ip(), tl.amount(), tl.discount(), tl.net(), new Xlsx.Pct(tl.share())));
        if (item) total.add(1, "");
        String title = t("ops.x.incomeTitle", t("ops.dim." + r.dim()), t("ops.kind." + r.kind()), r.from(), r.to());
        return new Xlsx().add(Xlsx.table(t("ops.x.incomeSheet"), title, heads, widths, rows, total)).bytes();
    }

    public byte[] matrix(Matrix m) {
        List<String> heads = new ArrayList<>();
        List<Integer> widths = new ArrayList<>();
        heads.add(t("ops.dim." + m.deptDim())); widths.add(18);
        for (Col c : m.cols()) { heads.add(OpsNames.pick(c.name(), c.nameEn())); widths.add(12); }
        heads.addAll(List.of(t("ops.f.amount"), t("ops.f.discount"), t("ops.f.net")));
        widths.addAll(List.of(14, 12, 14));
        List<List<Object>> rows = new ArrayList<>();
        for (MatrixRow r : m.rows()) rows.add(matrixRow(OpsNames.pick(r.name(), r.nameEn()), r, m.cols()));
        String title = t("ops.x.matrixTitle", t("ops.dim." + m.deptDim()), t("ops.kind." + m.kind()), m.from(), m.to());
        return new Xlsx().add(Xlsx.table(t("ops.x.matrixSheet"), title, heads, widths, rows, matrixRow(t("ops.f.total"), m.total(), m.cols()))).bytes();
    }

    private static List<Object> matrixRow(String name, MatrixRow r, List<Col> cols) {
        List<Object> row = new ArrayList<>();
        row.add(name);
        for (Col c : cols) row.add(r.cells().getOrDefault(c.code(), BigDecimal.ZERO.setScale(2)));
        row.addAll(List.of(r.amount(), r.discount(), r.net()));
        return row;
    }

    public byte[] daily(DailyReport d) {
        Xlsx x = new Xlsx();
        x.add(feeTable(t("ops.x.incomeSheet"), t("ops.x.dailyIncomeTitle", d.date()), d.byFee()));
        receiptTables(x, d.receipts(), t("ops.x.dailyReceiptTitle", d.date()));
        x.add(closeTable(d.closes(), d.unclosed(), t("ops.x.closeTitle", d.date(), d.date())));
        return x.bytes();
    }

    public byte[] monthly(MonthlyReport m) {
        Xlsx x = new Xlsx();
        List<String> heads = List.of(t("ops.f.date"), t("ops.f.op"), t("ops.f.ip"), t("ops.f.discount"), t("ops.f.net"), t("ops.method.CASH"),
                t("ops.method.MOBILE"), t("ops.method.INS_FUND"), t("ops.method.INS_ACCT"), t("ops.method.DEPOSIT"), t("ops.f.receipts"));
        List<List<Object>> rows = new ArrayList<>();
        for (DayLine l : m.days()) rows.add(dayRow(l.date().toString(), l));
        x.add(Xlsx.table(t("ops.x.daySheet"), t("ops.x.monthlyTitle", m.month()), heads, List.of(12, 14, 14, 12, 14, 14, 14, 14, 14, 14, 14), rows,
                dayRow(t("ops.f.total"), m.total())));
        x.add(feeTable(t("ops.x.feeSheet"), t("ops.x.monthlyFeeTitle", m.month()), m.byFee()));
        List<List<Object>> dr = new ArrayList<>();
        for (Line l : m.byDept()) dr.add(List.of(OpsNames.pick(l.name(), l.nameEn()), l.op(), l.ip(), l.amount(), l.discount(), l.net(), new Xlsx.Pct(l.share())));
        x.add(Xlsx.table(t("ops.x.deptSheet"), t("ops.x.monthlyDeptTitle", m.month()),
                List.of(t("ops.dim.ORDER_DEPT"), t("ops.f.op"), t("ops.f.ip"), t("ops.f.amount"), t("ops.f.discount"), t("ops.f.net"), t("ops.f.share")),
                List.of(20, 14, 14, 14, 12, 14, 10), dr, null));
        receiptTables(x, m.receipts(), t("ops.x.monthlyReceiptTitle", m.month()));
        return x.bytes();
    }

    public byte[] closes(CloseReport r) {
        return new Xlsx().add(closeTable(r.closes(), r.unclosed(), t("ops.x.closeTitle", r.from(), r.to()))).bytes();
    }

    private static List<Object> dayRow(String label, DayLine l) {
        return List.of(label, l.op(), l.ip(), l.discount(), l.net(), l.cash(), l.mobile(), l.fund(), l.acct(), l.deposit(), l.receipts());
    }

    private Xlsx.Table feeTable(String sheet, String title, List<FeeLine> fees) {
        List<List<Object>> rows = new ArrayList<>();
        BigDecimal op = BigDecimal.ZERO, ip = BigDecimal.ZERO, disc = BigDecimal.ZERO;
        for (FeeLine f : fees) {
            rows.add(List.of(OpsNames.pick(f.name(), f.nameEn()), f.op(), f.ip(), f.amount(), f.discount(), f.net()));
            op = op.add(f.op()); ip = ip.add(f.ip()); disc = disc.add(f.discount());
        }
        List<Object> total = List.of(t("ops.f.total"), op, ip, op.add(ip), disc, op.add(ip).subtract(disc));
        return Xlsx.table(sheet, title, List.of(t("ops.dim.FEE"), t("ops.f.op"), t("ops.f.ip"), t("ops.f.amount"), t("ops.f.discount"), t("ops.f.net")),
                List.of(18, 14, 14, 14, 12, 14), rows, total);
    }

    private void receiptTables(Xlsx x, Receipts r, String title) {
        List<List<Object>> rows = new ArrayList<>();
        r.methods().forEach((k, v) -> rows.add(List.of(t("ops.method." + k), v)));
        x.add(Xlsx.table(t("ops.x.methodSheet"), title, List.of(t("ops.f.method"), t("ops.f.amount")), List.of(18, 16), rows,
                List.of(t("ops.f.total"), r.total())));
        List<List<Object>> br = new ArrayList<>();
        for (BizLine b : r.byBiz()) br.add(List.of(t("ops.biz." + b.biz()), b.chargeCount(), b.chargeAmount(), b.refundCount(), b.refundAmount(), b.net()));
        x.add(Xlsx.table(t("ops.x.bizSheet"), title, List.of(t("ops.f.biz"), t("ops.f.chargeCount"), t("ops.f.chargeAmount"), t("ops.f.refundCount"),
                t("ops.f.refundAmount"), t("ops.f.net")), List.of(16, 10, 14, 10, 14, 14), br, null));
        List<String> heads = new ArrayList<>(List.of(t("ops.f.cashier")));
        FinanceReportService.METHODS.forEach(m -> heads.add(t("ops.method." + m)));
        heads.add(t("ops.f.total"));
        List<List<Object>> cr = new ArrayList<>();
        for (CashierLine c : r.byCashier()) {
            List<Object> row = new ArrayList<>(List.of(c.cashierName() == null ? "" : c.cashierName()));
            Map<String, BigDecimal> m = c.methods();
            FinanceReportService.METHODS.forEach(k -> row.add(m.getOrDefault(k, BigDecimal.ZERO.setScale(2))));
            row.add(c.total());
            cr.add(row);
        }
        x.add(Xlsx.table(t("ops.x.cashierSheet"), title, heads, List.of(14, 14, 14, 14, 14, 14, 14), cr, null));
    }

    private Xlsx.Table closeTable(List<CloseCheck> closes, List<Unclosed> unclosed, String title) {
        List<List<Object>> rows = new ArrayList<>();
        for (CloseCheck c : closes) {
            rows.add(List.of(c.closeNo(), c.cashierName() == null ? "" : c.cashierName(), str(c.startAt()), str(c.endAt()), t("ops.closeStatus." + c.status()),
                    c.stored().total(), c.calc().total(), c.stored().cash(), c.calc().cash(), c.stored().mobile(), c.calc().mobile(),
                    c.diff().zero() ? t("ops.f.ok") : t("ops.f.diffFound")));
        }
        for (Unclosed u : unclosed) {
            rows.add(List.of(t("ops.f.unclosed"), u.cashierName() == null ? "" : u.cashierName(), "", "", t("ops.f.unclosedCount", u.count()), u.amount(),
                    "", "", "", "", "", ""));
        }
        return Xlsx.table(t("ops.x.closeSheet"), title, List.of(t("ops.f.closeNo"), t("ops.f.cashier"), t("ops.f.startAt"), t("ops.f.endAt"),
                t("ops.f.status"), t("ops.f.closeTotal"), t("ops.f.calcTotal"), t("ops.f.closeCash"), t("ops.f.calcCash"), t("ops.f.closeMobile"),
                t("ops.f.calcMobile"), t("ops.f.check")), List.of(18, 10, 18, 18, 10, 14, 14, 14, 14, 14, 14, 10), rows, null);
    }

    private static String str(Object o) { return o == null ? "" : o.toString().replace('T', ' '); }
}
