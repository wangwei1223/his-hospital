package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.billing.BillingEntities.DailyClose;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 收费数据统计口径（供运营管理 OPS-01 财务核算使用，运营模块不直接读收费表）。
 * <ul>
 *   <li>收入（权责发生）：门诊 / 挂号费用按结算时间计入，退费按退费完成时间冲减；住院记账费用按记账时间计入（在院未结算的也计入，冲账为负数行）。
 *       优惠（折扣）按结算单内各明细金额比例分摊，尾差放在金额最大的明细上。</li>
 *   <li>收款（收付实现）：按结算 / 退费完成时间、支付方式汇总支付流水，口径与收费日结一致（收费单有完成时间、退费单已完成）。</li>
 * </ul>
 */
@Service
public class BillingStatsService {
    public static final Set<String> IP_SOURCES = Set.of(ChargeService.SOURCE_DAY, ChargeService.SOURCE_IPO, ChargeService.SOURCE_IPR,
            ChargeService.SOURCE_WARD);

    /** 一行收入：按日期、来源、开单 / 执行科室、医生、收费类别、项目汇总。kind：OP 门诊（含挂号）/ IP 住院。 */
    public record IncomeRow(LocalDate day, String kind, String sourceType, Long orderDeptId, Long execDeptId, Long doctorId, String feeCategory,
                            String itemType, String itemCode, String itemName, BigDecimal qty, BigDecimal amount, BigDecimal discount) {}

    /** 一行收款：一张结算 / 退费单的一种支付方式。kind：CHARGE / REFUND。 */
    public record ReceiptRow(Long settlementId, LocalDate day, Long cashierId, String cashierName, String bizType, String kind, String method,
                             BigDecimal amount) {}

    /** 日结单与按单据重算的金额。 */
    public record Amounts(BigDecimal total, BigDecimal discount, BigDecimal fund, BigDecimal acct, BigDecimal cash, BigDecimal mobile) {
        public static final Amounts ZERO = new Amounts(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        public Amounts minus(Amounts o) {
            return new Amounts(total.subtract(o.total), discount.subtract(o.discount), fund.subtract(o.fund), acct.subtract(o.acct),
                    cash.subtract(o.cash), mobile.subtract(o.mobile));
        }
        public boolean zero() {
            return total.signum() == 0 && discount.signum() == 0 && fund.signum() == 0 && acct.signum() == 0 && cash.signum() == 0 && mobile.signum() == 0;
        }
    }
    public record CloseCheck(Long id, String closeNo, Long cashierId, String cashierName, LocalDateTime startAt, LocalDateTime endAt, String status,
                             int chargeCount, int refundCount, Amounts stored, Amounts calc, Amounts diff, BigDecimal cashHanded, BigDecimal cashDiff) {}
    /** 期间内已完成但还没交日结的单据，按收费员。 */
    public record Unclosed(Long cashierId, String cashierName, int count, BigDecimal amount) {}

    // ------------------------------------------------------------------ SQL

    /** 原始汇总行（结算单 × 维度）。 */
    public static class Raw {
        public Long sid; public LocalDateTime t; public BigDecimal sdisc; public String src; public Long orderDept; public Long execDept;
        public Long doctor; public String fee; public String itemType; public String itemCode; public String itemName;
        public BigDecimal qty; public BigDecimal amount;
    }
    public static class RawReceipt {
        public Long sid; public LocalDateTime t; public Long cashierId; public String cashierName; public String biz; public String kind; public String method;
        public Integer cnt; public BigDecimal amount;
    }
    public static class RawVisitFee { public Long visitId; public BigDecimal amount; public BigDecimal drug; }
    public static class RawClose {
        public Long closeId; public BigDecimal total; public BigDecimal disc; public BigDecimal fund; public BigDecimal acct;
    }
    public static class RawClosePay {
        public Long closeId; public String method; public BigDecimal amount;
    }

    private static final String DIMS = "c.source_type AS src, c.order_dept_id AS order_dept, c.exec_dept_id AS exec_dept, c.doctor_id AS doctor, "
            + "c.fee_category AS fee, c.item_type AS item_type, c.item_code AS item_code, MAX(c.item_name) AS item_name, SUM(c.qty) AS qty";
    private static final String GROUP = "c.source_type, c.order_dept_id, c.exec_dept_id, c.doctor_id, c.fee_category, c.item_type, c.item_code";
    /** 收费单口径（与日结一致）：收费单有完成时间；退费单已完成。 */
    private static final String CHARGE_DONE = "s.kind = 'CHARGE' AND s.settled_at IS NOT NULL AND s.status <> 'CANCELLED'";
    private static final String REFUND_DONE = "s.kind = 'REFUND' AND s.status = 'SETTLED' AND s.settled_at IS NOT NULL";

    @Mapper
    public interface StatsMapper {
        @Select("SELECT s.id AS sid, s.settled_at AS t, s.discount_amount AS sdisc, " + DIMS + ", SUM(c.amount) AS amount "
                + "FROM bil_charge c JOIN bil_settlement s ON s.id = c.settlement_id "
                + "WHERE c.deleted = 0 AND s.deleted = 0 AND " + CHARGE_DONE + " AND s.biz_type IN ('REGISTER', 'OUTPATIENT') "
                + "AND s.settled_at >= #{f} AND s.settled_at < #{to} GROUP BY s.id, s.settled_at, s.discount_amount, " + GROUP)
        List<Raw> opCharged(@Param("f") LocalDateTime from, @Param("to") LocalDateTime to);

        @Select("SELECT s.id AS sid, s.settled_at AS t, s.discount_amount AS sdisc, " + DIMS + ", -SUM(c.amount) AS amount "
                + "FROM bil_charge c JOIN bil_settlement s ON s.id = c.refund_settlement_id "
                + "WHERE c.deleted = 0 AND s.deleted = 0 AND " + REFUND_DONE + " AND s.biz_type IN ('REGISTER', 'OUTPATIENT') "
                + "AND s.settled_at >= #{f} AND s.settled_at < #{to} GROUP BY s.id, s.settled_at, s.discount_amount, " + GROUP)
        List<Raw> opRefunded(@Param("f") LocalDateTime from, @Param("to") LocalDateTime to);

        @Select("SELECT MIN(c.charge_time) AS t, " + DIMS + ", SUM(c.amount) AS amount FROM bil_charge c "
                + "WHERE c.deleted = 0 AND c.status <> 'CANCELLED' AND c.source_type IN ('DAY', 'IPO', 'IPR', 'WARD') "
                + "AND c.charge_time >= #{f} AND c.charge_time < #{to} GROUP BY CAST(c.charge_time AS DATE), " + GROUP)
        List<Raw> ipCharged(@Param("f") LocalDateTime from, @Param("to") LocalDateTime to);

        @Select("SELECT s.id AS sid, s.settled_at AS t, s.cashier_id AS cashier_id, s.cashier_name AS cashier_name, s.biz_type AS biz, "
                + "s.kind AS kind, p.method AS method, SUM(p.amount) AS amount "
                + "FROM bil_payment p JOIN bil_settlement s ON s.id = p.settlement_id "
                + "WHERE p.deleted = 0 AND s.deleted = 0 AND p.status = 'SUCCESS' AND ((" + CHARGE_DONE + ") OR (" + REFUND_DONE + ")) "
                + "AND s.settled_at >= #{f} AND s.settled_at < #{to} "
                + "GROUP BY s.id, s.settled_at, s.cashier_id, s.cashier_name, s.biz_type, s.kind, p.method")
        List<RawReceipt> receipts(@Param("f") LocalDateTime from, @Param("to") LocalDateTime to);

        @Select("<script>SELECT s.daily_close_id AS close_id, SUM(s.total_amount) AS total, SUM(s.discount_amount) AS disc, SUM(s.fund_pay) AS fund, "
                + "SUM(s.acct_pay) AS acct FROM bil_settlement s WHERE s.deleted = 0 AND s.daily_close_id IN "
                + "<foreach collection='ids' item='i' open='(' separator=',' close=')'>#{i}</foreach> GROUP BY s.daily_close_id</script>")
        List<RawClose> closeSums(@Param("ids") Collection<Long> closeIds);

        @Select("<script>SELECT s.daily_close_id AS close_id, p.method AS method, SUM(p.amount) AS amount "
                + "FROM bil_payment p JOIN bil_settlement s ON s.id = p.settlement_id WHERE p.deleted = 0 AND s.deleted = 0 AND p.status = 'SUCCESS' "
                + "AND s.daily_close_id IN <foreach collection='ids' item='i' open='(' separator=',' close=')'>#{i}</foreach> "
                + "GROUP BY s.daily_close_id, p.method</script>")
        List<RawClosePay> closePays(@Param("ids") Collection<Long> closeIds);

        @Select("<script>SELECT c.visit_id AS visit_id, SUM(c.amount) AS amount, "
                + "SUM(CASE WHEN c.item_type = 'DRUG' THEN c.amount ELSE 0 END) AS drug FROM bil_charge c "
                + "WHERE c.deleted = 0 AND c.status != 'CANCELLED' AND c.source_type IN ('DAY', 'IPO', 'IPR', 'WARD') AND c.visit_id IN "
                + "<foreach collection='ids' item='i' open='(' separator=',' close=')'>#{i}</foreach> GROUP BY c.visit_id</script>")
        List<RawVisitFee> ipVisitFees(@Param("ids") Collection<Long> admissionIds);

        @Select("SELECT s.cashier_id AS cashier_id, MAX(s.cashier_name) AS cashier_name, COUNT(*) AS cnt, "
                + "SUM(s.total_amount - s.discount_amount) AS amount FROM bil_settlement s "
                + "WHERE s.deleted = 0 AND s.daily_close_id IS NULL AND ((" + CHARGE_DONE + ") OR (" + REFUND_DONE + ")) "
                + "AND s.settled_at >= #{f} AND s.settled_at < #{to} GROUP BY s.cashier_id")
        List<RawReceipt> unclosed(@Param("f") LocalDateTime from, @Param("to") LocalDateTime to);
    }

    private final StatsMapper stats;
    private final BillingMappers.DailyCloseMapper closes;

    public BillingStatsService(StatsMapper stats, BillingMappers.DailyCloseMapper closes) {
        this.stats = stats; this.closes = closes;
    }

    // ------------------------------------------------------------------ 收入

    /** 期间 [from, to] 的收入明细（按日汇总）。 */
    public List<IncomeRow> income(LocalDate from, LocalDate to) {
        LocalDateTime f = from.atStartOfDay(), t = to.plusDays(1).atStartOfDay();
        List<IncomeRow> out = new ArrayList<>();
        allocate(stats.opCharged(f, t), out, false);
        allocate(stats.opRefunded(f, t), out, true);
        for (Raw r : stats.ipCharged(f, t)) out.add(row(r, "IP", r.amount, BigDecimal.ZERO));
        return out;
    }

    /** 按结算单分摊优惠：每张单按明细金额比例分，尾差放金额绝对值最大的一行。退费单的优惠为负数，退掉的明细金额也取负数。 */
    private static void allocate(List<Raw> raws, List<IncomeRow> out, boolean refund) {
        Map<Long, List<Raw>> by = new LinkedHashMap<>();
        raws.forEach(r -> by.computeIfAbsent(r.sid, k -> new ArrayList<>()).add(r));
        for (List<Raw> list : by.values()) {
            BigDecimal disc = nz(list.get(0).sdisc);
            if (refund && disc.signum() > 0) disc = disc.negate();
            BigDecimal base = list.stream().map(r -> nz(r.amount)).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal[] parts = split(disc, list.stream().map(r -> nz(r.amount)).toList(), base);
            for (int i = 0; i < list.size(); i++) {
                Raw r = list.get(i);
                if (refund && r.qty != null) r.qty = r.qty.negate();   // 退费数量冲减
                out.add(row(r, "OP", nz(r.amount), parts[i]));
            }
        }
    }

    /** 把 total 按 weights 比例拆分（保留 2 位），各份之和等于 total。 */
    static BigDecimal[] split(BigDecimal total, List<BigDecimal> weights, BigDecimal base) {
        BigDecimal[] parts = new BigDecimal[weights.size()];
        if (total.signum() == 0 || base.signum() == 0) {
            Arrays.fill(parts, BigDecimal.ZERO.setScale(2));
            if (total.signum() != 0 && parts.length > 0) parts[0] = total;
            return parts;
        }
        BigDecimal sum = BigDecimal.ZERO;
        int maxAt = 0;
        for (int i = 0; i < weights.size(); i++) {
            parts[i] = total.multiply(weights.get(i)).divide(base, 2, RoundingMode.HALF_UP);
            sum = sum.add(parts[i]);
            if (weights.get(i).abs().compareTo(weights.get(maxAt).abs()) > 0) maxAt = i;
        }
        parts[maxAt] = parts[maxAt].add(total.subtract(sum));
        return parts;
    }

    private static IncomeRow row(Raw r, String kind, BigDecimal amount, BigDecimal discount) {
        return new IncomeRow(r.t.toLocalDate(), kind, r.src, r.orderDept, r.execDept, r.doctor, r.fee != null ? r.fee : r.itemType, r.itemType,
                r.itemCode, r.itemName, nz(r.qty), amount, discount);
    }

    /** 住院费用合计与其中药品费用（按住院记录，不含已作废，冲账已抵减）。 */
    public record VisitFee(BigDecimal amount, BigDecimal drug) {}

    public Map<Long, VisitFee> ipVisitFees(Collection<Long> admissionIds) {
        Map<Long, VisitFee> m = new HashMap<>();
        if (admissionIds == null || admissionIds.isEmpty()) return m;
        List<Long> ids = new ArrayList<>(admissionIds);
        for (int i = 0; i < ids.size(); i += 500)
            for (RawVisitFee r : stats.ipVisitFees(ids.subList(i, Math.min(ids.size(), i + 500)))) m.put(r.visitId, new VisitFee(nz(r.amount), nz(r.drug)));
        return m;
    }

    // ------------------------------------------------------------------ 收款

    public List<ReceiptRow> receipts(LocalDate from, LocalDate to) {
        return stats.receipts(from.atStartOfDay(), to.plusDays(1).atStartOfDay()).stream()
                .map(r -> new ReceiptRow(r.sid, r.t.toLocalDate(), r.cashierId, r.cashierName, r.biz, r.kind, r.method, nz(r.amount))).toList();
    }

    // ------------------------------------------------------------------ 日结核对

    /** 交账时间在 [from, to] 内的日结单：日结单上的金额与按所含单据重算的金额对比，差异应为 0。 */
    public List<CloseCheck> closeChecks(LocalDate from, LocalDate to) {
        List<DailyClose> list = closes.selectList(new LambdaQueryWrapper<DailyClose>()
                .ge(DailyClose::getEndAt, from.atStartOfDay()).lt(DailyClose::getEndAt, to.plusDays(1).atStartOfDay())
                .orderByAsc(DailyClose::getEndAt));
        if (list.isEmpty()) return List.of();
        List<Long> ids = list.stream().map(DailyClose::getId).toList();
        Map<Long, RawClose> sums = new HashMap<>();
        stats.closeSums(ids).forEach(r -> sums.put(r.closeId, r));
        Map<Long, Map<String, BigDecimal>> pays = new HashMap<>();
        stats.closePays(ids).forEach(r -> pays.computeIfAbsent(r.closeId, k -> new HashMap<>()).merge(r.method, nz(r.amount), BigDecimal::add));
        List<CloseCheck> out = new ArrayList<>();
        for (DailyClose c : list) {
            Amounts stored = new Amounts(nz(c.getTotalAmount()), nz(c.getDiscountAmount()), nz(c.getFundPay()), nz(c.getAcctPay()),
                    nz(c.getCashAmount()), nz(c.getMobileAmount()));
            RawClose s = sums.get(c.getId());
            Map<String, BigDecimal> p = pays.getOrDefault(c.getId(), Map.of());
            Amounts calc = s == null ? Amounts.ZERO : new Amounts(nz(s.total), nz(s.disc), nz(s.fund), nz(s.acct),
                    p.getOrDefault(Payment.CASH, BigDecimal.ZERO), p.getOrDefault(Payment.MOBILE, BigDecimal.ZERO));
            out.add(new CloseCheck(c.getId(), c.getCloseNo(), c.getCashierId(), c.getCashierName(), c.getStartAt(), c.getEndAt(), c.getStatus(),
                    c.getChargeCount(), c.getRefundCount(), stored, calc, stored.minus(calc), c.getCashHanded(), c.getCashDiff()));
        }
        return out;
    }

    public List<Unclosed> unclosed(LocalDate from, LocalDate to) {
        return stats.unclosed(from.atStartOfDay(), to.plusDays(1).atStartOfDay()).stream()
                .map(r -> new Unclosed(r.cashierId, r.cashierName, r.cnt == null ? 0 : r.cnt, nz(r.amount))).toList();
    }

    private static BigDecimal nz(BigDecimal b) { return b == null ? BigDecimal.ZERO : b; }
}
