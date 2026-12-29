package com.his.ops;

import com.his.billing.BillingStatsService;
import com.his.billing.BillingStatsService.CloseCheck;
import com.his.billing.BillingStatsService.IncomeRow;
import com.his.billing.BillingStatsService.ReceiptRow;
import com.his.billing.BillingStatsService.Unclosed;
import com.his.common.exception.BizException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.Function;

/**
 * 财务核算（OPS-01）：收入按科室、医生、收费类别、项目、来源核算；收款按支付方式、业务、收费员汇总；日报、月报；日结核对（差异应为 0）。
 * 收入口径见 {@link BillingStatsService}：门诊按结算时间、住院按记账时间；优惠按明细金额比例分摊；实收 = 应收 − 优惠。
 */
@Service
public class FinanceReportService {
    public static final List<String> DIMS = List.of("ORDER_DEPT", "EXEC_DEPT", "DOCTOR", "FEE", "ITEM", "SOURCE", "DAY");
    public static final List<String> KINDS = List.of("ALL", "OP", "IP");
    /** 支付方式显示顺序。 */
    public static final List<String> METHODS = List.of("CASH", "MOBILE", "INS_FUND", "INS_ACCT", "DEPOSIT");
    static final int MAX_DAYS = 366;
    private static final BigDecimal Z = BigDecimal.ZERO.setScale(2);

    public record Line(String key, String name, String nameEn, BigDecimal op, BigDecimal ip, BigDecimal amount, BigDecimal discount, BigDecimal net,
                       BigDecimal qty, BigDecimal share) {}
    public record IncomeReport(LocalDate from, LocalDate to, String dim, String kind, List<Line> rows, Line total) {}

    public record Col(String code, String name, String nameEn) {}
    public record MatrixRow(String key, String name, String nameEn, Map<String, BigDecimal> cells, BigDecimal amount, BigDecimal discount,
                            BigDecimal net) {}
    public record Matrix(LocalDate from, LocalDate to, String deptDim, String kind, List<Col> cols, List<MatrixRow> rows, MatrixRow total) {}

    public record BizLine(String biz, int chargeCount, BigDecimal chargeAmount, int refundCount, BigDecimal refundAmount, BigDecimal net) {}
    public record CashierLine(Long cashierId, String cashierName, Map<String, BigDecimal> methods, BigDecimal total) {}
    /** 收款：funds = 现金 + 移动支付（实际收到的钱，含预交金、减去退款）；insurance = 统筹 + 个人账户；deposit = 预交金冲抵（内部结转）。 */
    public record Receipts(Map<String, BigDecimal> methods, List<BizLine> byBiz, List<CashierLine> byCashier, BigDecimal funds, BigDecimal insurance,
                           BigDecimal deposit, BigDecimal total) {}

    public record Summary(BigDecimal op, BigDecimal ip, BigDecimal amount, BigDecimal discount, BigDecimal net) {}
    public record FeeLine(String code, String name, String nameEn, BigDecimal op, BigDecimal ip, BigDecimal amount, BigDecimal discount,
                          BigDecimal net) {}
    public record DailyReport(LocalDate date, Summary income, List<FeeLine> byFee, Receipts receipts, List<CloseCheck> closes,
                              List<Unclosed> unclosed, boolean closesOk) {}

    public record DayLine(LocalDate date, BigDecimal op, BigDecimal ip, BigDecimal discount, BigDecimal net, BigDecimal cash, BigDecimal mobile,
                          BigDecimal fund, BigDecimal acct, BigDecimal deposit, BigDecimal receipts) {}
    public record MonthlyReport(String month, List<DayLine> days, DayLine total, List<FeeLine> byFee, List<Line> byDept, Receipts receipts) {}

    public record CloseReport(LocalDate from, LocalDate to, List<CloseCheck> closes, List<Unclosed> unclosed, int diffCount,
                              BigDecimal closedAmount, BigDecimal unclosedAmount) {}

    private final BillingStatsService stats;
    private final OpsNames names;


    private OpsIncome extraIncome;

    /** 并入已入账的应急收费（单元测试不注入时只取收费系统收入）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setExtraIncome(OpsIncome x) { this.extraIncome = x; }

    private java.util.List<com.his.billing.BillingStatsService.IncomeRow> income(java.time.LocalDate from, java.time.LocalDate to) {
        var rows = stats.income(from, to);
        return extraIncome == null ? rows : extraIncome.withEmergency(rows, from, to);
    }

    public FinanceReportService(BillingStatsService stats, OpsNames names) {
        this.stats = stats; this.names = names;
    }

    // ------------------------------------------------------------------ 收入分析

    public IncomeReport income(LocalDate from, LocalDate to, String dim, String kind) {
        checkRange(from, to);
        String d = DIMS.contains(dim) ? dim : "ORDER_DEPT";
        String k = KINDS.contains(kind) ? kind : "ALL";
        List<IncomeRow> rows = filter(income(from, to), k);
        return new IncomeReport(from, to, d, k, group(rows, d), totalLine(rows));
    }

    /** 科室 × 收费类别（应收金额），右侧为优惠和实收。 */
    public Matrix matrix(LocalDate from, LocalDate to, String deptDim, String kind) {
        checkRange(from, to);
        String dd = "EXEC_DEPT".equals(deptDim) ? "EXEC_DEPT" : "ORDER_DEPT";
        String k = KINDS.contains(kind) ? kind : "ALL";
        List<IncomeRow> rows = filter(income(from, to), k);
        Map<String, BigDecimal> feeTotals = new HashMap<>();
        rows.forEach(r -> feeTotals.merge(r.feeCategory(), r.amount(), BigDecimal::add));
        List<Col> cols = names.feeOrder(feeTotals.keySet()).stream().map(c -> new Col(c, names.feeName(c), names.feeNameEn(c))).toList();
        Map<Long, List<IncomeRow>> byDept = new LinkedHashMap<>();
        Function<IncomeRow, Long> dept = "EXEC_DEPT".equals(dd) ? IncomeRow::execDeptId : IncomeRow::orderDeptId;
        rows.forEach(r -> byDept.computeIfAbsent(dept.apply(r), x -> new ArrayList<>()).add(r));
        names.loadDepts();
        List<MatrixRow> out = new ArrayList<>();
        byDept.forEach((id, list) -> out.add(matrixRow(id == null ? "-" : id.toString(), names.deptName(id), names.deptNameEn(id), list)));
        out.sort(Comparator.comparing(MatrixRow::net).reversed());
        MatrixRow total = matrixRow("TOTAL", null, null, rows);
        return new Matrix(from, to, dd, k, cols, out, total);
    }

    private static MatrixRow matrixRow(String key, String name, String nameEn, List<IncomeRow> list) {
        Map<String, BigDecimal> cells = new LinkedHashMap<>();
        BigDecimal amt = Z, disc = Z;
        for (IncomeRow r : list) {
            cells.merge(r.feeCategory(), r.amount(), BigDecimal::add);
            amt = amt.add(r.amount());
            disc = disc.add(r.discount());
        }
        return new MatrixRow(key, name, nameEn, cells, amt, disc, amt.subtract(disc));
    }

    // ------------------------------------------------------------------ 日报 / 月报

    public DailyReport daily(LocalDate date) {
        if (date == null) throw new BizException("ops.dateRequired");
        List<IncomeRow> rows = income(date, date);
        List<CloseCheck> closes = stats.closeChecks(date, date);
        return new DailyReport(date, summary(rows), byFee(rows), receipts(stats.receipts(date, date)), closes, stats.unclosed(date, date),
                closes.stream().allMatch(c -> c.diff().zero()));
    }

    public MonthlyReport monthly(String month) {
        YearMonth ym = parseMonth(month);
        LocalDate from = ym.atDay(1), to = ym.atEndOfMonth();
        List<IncomeRow> rows = income(from, to);
        List<ReceiptRow> recs = stats.receipts(from, to);
        Map<LocalDate, List<IncomeRow>> inc = new HashMap<>();
        rows.forEach(r -> inc.computeIfAbsent(r.day(), x -> new ArrayList<>()).add(r));
        Map<LocalDate, List<ReceiptRow>> rec = new HashMap<>();
        recs.forEach(r -> rec.computeIfAbsent(r.day(), x -> new ArrayList<>()).add(r));
        List<DayLine> days = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) days.add(dayLine(d, inc.getOrDefault(d, List.of()), rec.getOrDefault(d, List.of())));
        DayLine total = dayLine(null, rows, recs);
        List<Line> byDept = group(rows, "ORDER_DEPT");
        return new MonthlyReport(ym.toString(), days, total, byFee(rows), byDept, receipts(recs));
    }

    private static DayLine dayLine(LocalDate d, List<IncomeRow> inc, List<ReceiptRow> rec) {
        BigDecimal op = Z, ip = Z, disc = Z;
        for (IncomeRow r : inc) {
            if ("IP".equals(r.kind())) ip = ip.add(r.amount()); else op = op.add(r.amount());
            disc = disc.add(r.discount());
        }
        Map<String, BigDecimal> m = new HashMap<>();
        rec.forEach(r -> m.merge(r.method(), r.amount(), BigDecimal::add));
        BigDecimal all = m.values().stream().reduce(Z, BigDecimal::add);
        return new DayLine(d, op, ip, disc, op.add(ip).subtract(disc), m.getOrDefault("CASH", Z), m.getOrDefault("MOBILE", Z),
                m.getOrDefault("INS_FUND", Z), m.getOrDefault("INS_ACCT", Z), m.getOrDefault("DEPOSIT", Z), all);
    }

    // ------------------------------------------------------------------ 日结核对

    public CloseReport closes(LocalDate from, LocalDate to) {
        checkRange(from, to);
        List<CloseCheck> list = stats.closeChecks(from, to);
        List<Unclosed> un = stats.unclosed(from, to);
        int diff = (int) list.stream().filter(c -> !c.diff().zero()).count();
        BigDecimal closed = list.stream().map(c -> c.stored().total().subtract(c.stored().discount())).reduce(Z, BigDecimal::add);
        BigDecimal open = un.stream().map(Unclosed::amount).reduce(Z, BigDecimal::add);
        return new CloseReport(from, to, list, un, diff, closed, open);
    }

    // ------------------------------------------------------------------ 内部

    private Receipts receipts(List<ReceiptRow> rows) {
        Map<String, BigDecimal> methods = new LinkedHashMap<>();
        METHODS.forEach(m -> methods.put(m, Z));
        Map<String, Set<Long>[]> cnt = new TreeMap<>();
        Map<String, BigDecimal[]> amt = new TreeMap<>();
        Map<Long, CashierLine> cashiers = new LinkedHashMap<>();
        for (ReceiptRow r : rows) {
            methods.merge(r.method(), r.amount(), BigDecimal::add);
            int i = "REFUND".equals(r.kind()) ? 1 : 0;
            @SuppressWarnings("unchecked")
            Set<Long>[] c = cnt.computeIfAbsent(r.bizType(), x -> new Set[]{new HashSet<Long>(), new HashSet<Long>()});
            c[i].add(r.settlementId());
            BigDecimal[] a = amt.computeIfAbsent(r.bizType(), x -> new BigDecimal[]{Z, Z});
            a[i] = a[i].add(r.amount());
            CashierLine cl = cashiers.get(r.cashierId());
            Map<String, BigDecimal> m = cl == null ? new LinkedHashMap<>() : cl.methods();
            m.merge(r.method(), r.amount(), BigDecimal::add);
            cashiers.put(r.cashierId(), new CashierLine(r.cashierId(), r.cashierName(), m, (cl == null ? Z : cl.total()).add(r.amount())));
        }
        List<BizLine> biz = new ArrayList<>();
        amt.forEach((k, a) -> biz.add(new BizLine(k, cnt.get(k)[0].size(), a[0], cnt.get(k)[1].size(), a[1], a[0].add(a[1]))));
        BigDecimal funds = methods.get("CASH").add(methods.get("MOBILE"));
        BigDecimal ins = methods.get("INS_FUND").add(methods.get("INS_ACCT"));
        BigDecimal total = methods.values().stream().reduce(Z, BigDecimal::add);
        return new Receipts(methods, biz, new ArrayList<>(cashiers.values()), funds, ins, methods.get("DEPOSIT"), total);
    }

    private static Summary summary(List<IncomeRow> rows) {
        BigDecimal op = Z, ip = Z, disc = Z;
        for (IncomeRow r : rows) {
            if ("IP".equals(r.kind())) ip = ip.add(r.amount()); else op = op.add(r.amount());
            disc = disc.add(r.discount());
        }
        return new Summary(op, ip, op.add(ip), disc, op.add(ip).subtract(disc));
    }

    private List<FeeLine> byFee(List<IncomeRow> rows) {
        Map<String, BigDecimal[]> m = new HashMap<>();
        for (IncomeRow r : rows) {
            BigDecimal[] a = m.computeIfAbsent(r.feeCategory(), x -> new BigDecimal[]{Z, Z, Z});
            if ("IP".equals(r.kind())) a[1] = a[1].add(r.amount()); else a[0] = a[0].add(r.amount());
            a[2] = a[2].add(r.discount());
        }
        List<FeeLine> out = new ArrayList<>();
        for (String c : names.feeOrder(m.keySet())) {
            BigDecimal[] a = m.get(c);
            BigDecimal amt = a[0].add(a[1]);
            out.add(new FeeLine(c, names.feeName(c), names.feeNameEn(c), a[0], a[1], amt, a[2], amt.subtract(a[2])));
        }
        return out;
    }

    private List<Line> group(List<IncomeRow> rows, String dim) {
        Function<IncomeRow, String> key = switch (dim) {
            case "EXEC_DEPT" -> r -> str(r.execDeptId());
            case "DOCTOR" -> r -> str(r.doctorId());
            case "FEE" -> IncomeRow::feeCategory;
            case "ITEM" -> r -> r.itemType() + ":" + r.itemCode();
            case "SOURCE" -> IncomeRow::sourceType;
            case "DAY" -> r -> r.day().toString();
            default -> r -> str(r.orderDeptId());
        };
        Map<String, List<IncomeRow>> by = new LinkedHashMap<>();
        rows.forEach(r -> by.computeIfAbsent(key.apply(r), x -> new ArrayList<>()).add(r));
        if (dim.endsWith("_DEPT")) names.loadDepts();
        if ("DOCTOR".equals(dim)) names.loadStaff(rows.stream().map(IncomeRow::doctorId).filter(Objects::nonNull).toList());
        BigDecimal totalNet = rows.stream().map(r -> r.amount().subtract(r.discount())).reduce(Z, BigDecimal::add);
        List<Line> out = new ArrayList<>();
        by.forEach((k, list) -> {
            IncomeRow f = list.get(0);
            String name, nameEn;
            switch (dim) {
                case "ORDER_DEPT", "EXEC_DEPT" -> {
                    Long id = "EXEC_DEPT".equals(dim) ? f.execDeptId() : f.orderDeptId();
                    name = names.deptName(id); nameEn = names.deptNameEn(id);
                }
                case "DOCTOR" -> { name = names.staffName(f.doctorId()); nameEn = names.staffNameEn(f.doctorId()); }
                case "FEE" -> { name = names.feeName(k); nameEn = names.feeNameEn(k); }
                case "ITEM" -> { name = f.itemName(); nameEn = null; }
                case "SOURCE" -> { name = names.label("ops.src." + k); nameEn = null; }
                default -> { name = k; nameEn = null; }
            }
            Line l = line(k, name, nameEn, list, "ITEM".equals(dim));
            out.add(withShare(l, totalNet));
        });
        if ("DAY".equals(dim)) out.sort(Comparator.comparing(Line::key));
        else out.sort(Comparator.comparing(Line::net).reversed().thenComparing(Line::key));
        return out;
    }

    private static Line line(String key, String name, String nameEn, List<IncomeRow> list, boolean qty) {
        BigDecimal op = Z, ip = Z, disc = Z, q = BigDecimal.ZERO;
        for (IncomeRow r : list) {
            if ("IP".equals(r.kind())) ip = ip.add(r.amount()); else op = op.add(r.amount());
            disc = disc.add(r.discount());
            q = q.add(r.qty());
        }
        BigDecimal amt = op.add(ip);
        return new Line(key, name, nameEn, op, ip, amt, disc, amt.subtract(disc), qty ? q.stripTrailingZeros() : null, null);
    }

    private static Line withShare(Line l, BigDecimal totalNet) {
        BigDecimal share = totalNet.signum() == 0 ? BigDecimal.ZERO : l.net().divide(totalNet, 4, RoundingMode.HALF_UP);
        return new Line(l.key(), l.name(), l.nameEn(), l.op(), l.ip(), l.amount(), l.discount(), l.net(), l.qty(), share);
    }

    private static Line totalLine(List<IncomeRow> rows) {
        Line l = line("TOTAL", null, null, rows, false);
        return new Line(l.key(), null, null, l.op(), l.ip(), l.amount(), l.discount(), l.net(), null, rows.isEmpty() ? BigDecimal.ZERO : BigDecimal.ONE);
    }

    private static List<IncomeRow> filter(List<IncomeRow> rows, String kind) {
        if ("ALL".equals(kind)) return rows;
        return rows.stream().filter(r -> kind.equals(r.kind())).toList();
    }

    static void checkRange(LocalDate from, LocalDate to) {
        if (from == null || to == null) throw new BizException("ops.dateRequired");
        if (to.isBefore(from)) throw new BizException("ops.dateOrder");
        if (from.plusDays(MAX_DAYS).isBefore(to)) throw new BizException("ops.rangeTooLong", MAX_DAYS);
    }

    static YearMonth parseMonth(String month) {
        try {
            return YearMonth.parse(month);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new BizException("ops.monthInvalid");
        }
    }

    private static String str(Long id) { return id == null ? "-" : id.toString(); }
}
