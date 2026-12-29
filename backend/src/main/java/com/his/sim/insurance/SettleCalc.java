package com.his.sim.insurance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 模拟医保的费用分割与结算计算（门诊统筹，简化的通用规则，参数可在模拟设置中调整）：
 * <pre>
 * 明细：丙类/目录外 → 全自费；否则 超限价部分自付，剩余按自付比例先行自付，余下为"符合范围"
 * 结算：符合范围先扣起付线余额，再按统筹比例支付，受年度限额约束
 *      个人负担 = 总费用 − 基金支付；职工可用个人账户支付个人负担，余下现金
 * </pre>
 * 金额逐项四舍五入到分。
 */
public final class SettleCalc {
    private SettleCalc() {}

    public record Line(BigDecimal amt, BigDecimal cnt, BigDecimal pric, String lv, BigDecimal selfpayProp, BigDecimal limit) {}
    public record LineSplit(BigDecimal fulamtOwnpay, BigDecimal overlmt, BigDecimal preselfpay, BigDecimal inscp) {}
    public record Params(BigDecimal deductible, BigDecimal ratio, BigDecimal cap) {}
    public record State(BigDecimal dedcPaid, BigDecimal poolPaid, BigDecimal balance) {}
    public record Result(BigDecimal medfee, BigDecimal fulamtOwnpay, BigDecimal overlmt, BigDecimal preselfpay, BigDecimal inscp,
                         BigDecimal dedc, BigDecimal hifp, BigDecimal poolPropSelfpay, BigDecimal fund, BigDecimal psnPart,
                         BigDecimal acct, BigDecimal cash) {}

    static BigDecimal r2(BigDecimal v) { return v.setScale(2, RoundingMode.HALF_UP); }
    private static BigDecimal z(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    public static LineSplit split(Line l) {
        BigDecimal amt = r2(l.amt());
        if (l.lv() == null || "03".equals(l.lv())) return new LineSplit(amt, BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2));
        BigDecimal over = BigDecimal.ZERO;
        if (l.limit() != null && l.pric() != null && l.pric().compareTo(l.limit()) > 0)
            over = r2(l.pric().subtract(l.limit()).multiply(z(l.cnt()))).min(amt);
        BigDecimal base = amt.subtract(over);
        BigDecimal pre = r2(base.multiply(z(l.selfpayProp())));
        return new LineSplit(BigDecimal.ZERO.setScale(2), r2(over), pre, base.subtract(pre));
    }

    public static Result settle(List<LineSplit> lines, List<BigDecimal> amounts, Params p, State s, boolean acctAllowed) {
        BigDecimal medfee = r2(amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        BigDecimal ful = lines.stream().map(LineSplit::fulamtOwnpay).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal over = lines.stream().map(LineSplit::overlmt).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal pre = lines.stream().map(LineSplit::preselfpay).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal inscp = lines.stream().map(LineSplit::inscp).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal dedcRemain = p.deductible().subtract(z(s.dedcPaid())).max(BigDecimal.ZERO);
        BigDecimal dedc = inscp.min(dedcRemain);
        BigDecimal poolBase = inscp.subtract(dedc);
        BigDecimal capRemain = p.cap().subtract(z(s.poolPaid())).max(BigDecimal.ZERO);
        BigDecimal hifp = r2(poolBase.multiply(p.ratio())).min(capRemain);
        BigDecimal poolSelf = poolBase.subtract(hifp);
        BigDecimal psnPart = medfee.subtract(hifp);
        BigDecimal acct = acctAllowed ? z(s.balance()).min(psnPart).max(BigDecimal.ZERO) : BigDecimal.ZERO;
        return new Result(medfee, r2(ful), r2(over), r2(pre), r2(inscp), r2(dedc), r2(hifp), r2(poolSelf), r2(hifp),
                r2(psnPart), r2(acct), r2(psnPart.subtract(acct)));
    }
}
