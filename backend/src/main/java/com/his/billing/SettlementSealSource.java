package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.integrity.SealService;
import com.his.integrity.SealSource;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 结算单封签（收费、退费、住院结算/冲销）。纳入：表头金额与身份字段 + 封签时归属的费用明细（数量、单价、金额、项目）
 * + 成功的支付明细（方式、金额）。状态、日结号、医保流水号等会合法变化的字段不纳入。
 */
@Component
public class SettlementSealSource implements SealSource {
    /** 已进入终态的结算单：完成的收费单（含之后被部分/全部退费的）和完成的退费单。 */
    static final List<String> FINAL = List.of(Settlement.SETTLED, Settlement.REFUNDED, Settlement.PARTIAL, Settlement.REFUNDING);

    private final BillingMappers.SettlementMapper settlements;
    private final BillingMappers.ChargeMapper charges;
    private final BillingMappers.PaymentMapper payments;

    public SettlementSealSource(BillingMappers.SettlementMapper settlements, BillingMappers.ChargeMapper charges,
                                BillingMappers.PaymentMapper payments) {
        this.settlements = settlements; this.charges = charges; this.payments = payments;
    }

    @Override public String bizType() { return SealService.SETTLEMENT; }

    @Override
    public String members(long id) {
        List<Long> c = charges.selectList(new LambdaQueryWrapper<Charge>().select(Charge::getId)
                        .and(w -> w.eq(Charge::getSettlementId, id).or().eq(Charge::getRefundSettlementId, id)))
                .stream().map(Charge::getId).sorted().toList();
        List<Long> p = payments.selectList(new LambdaQueryWrapper<Payment>().select(Payment::getId)
                        .eq(Payment::getSettlementId, id).eq(Payment::getStatus, Payment.SUCCESS))
                .stream().map(Payment::getId).sorted().toList();
        return "c:" + join(c) + ";p:" + join(p);
    }

    @Override
    public String canonical(long id, String members) {
        Settlement s = settlements.selectById(id);
        if (s == null || s.getSettledAt() == null) return null;
        StringBuilder sb = new StringBuilder();
        add(sb, s.getSettleNo(), s.getKind(), s.getOrigSettlementId(), s.getPatientId(), s.getVisitId(), s.getBizType(),
                s.getSettleType(), s.getTotalAmount(), s.getFundPay(), s.getAcctPay(), s.getSelfPay(), s.getDiscountAmount(),
                s.getDiscountRate(), s.getCashierId(), s.getSettledAt());
        Map<String, List<Long>> m = parse(members);
        List<Long> cids = m.getOrDefault("c", List.of()), pids = m.getOrDefault("p", List.of());
        Map<Long, Charge> cs = cids.isEmpty() ? Map.of() : charges.selectByIds(cids).stream()
                .collect(Collectors.toMap(Charge::getId, x -> x));
        for (Long cid : cids) {
            Charge c = cs.get(cid);
            sb.append("|C");
            if (c == null) add(sb, cid, "MISSING");
            else add(sb, cid, c.getItemCode(), c.getQty(), c.getUnitPrice(), c.getAmount());
        }
        Map<Long, Payment> ps = pids.isEmpty() ? Map.of() : payments.selectByIds(pids).stream()
                .collect(Collectors.toMap(Payment::getId, x -> x));
        for (Long pid : pids) {
            Payment p = ps.get(pid);
            sb.append("|P");
            if (p == null || !Objects.equals(p.getSettlementId(), id)) add(sb, pid, "MISSING");
            else add(sb, pid, p.getMethod(), p.getAmount());
        }
        return sb.toString();
    }

    @Override
    public List<Long> finalIds(long afterId, int limit) {
        return settlements.selectList(new LambdaQueryWrapper<Settlement>().select(Settlement::getId)
                        .in(Settlement::getStatus, FINAL).isNotNull(Settlement::getSettledAt).gt(Settlement::getId, afterId)
                        .orderByAsc(Settlement::getId).last("LIMIT " + limit))
                .stream().map(Settlement::getId).toList();
    }

    @Override
    public Map<Long, String> labels(Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return settlements.selectByIds(ids).stream().collect(Collectors.toMap(Settlement::getId,
                s -> s.getSettleNo() == null ? String.valueOf(s.getId()) : s.getSettleNo()));
    }

    // ------------------------------------------------------------------ 规范化

    static void add(StringBuilder sb, Object... vals) {
        for (Object v : vals) {
            String x;
            if (v == null) { sb.append("~;"); continue; }
            if (v instanceof BigDecimal d) x = d.signum() == 0 ? "0" : d.stripTrailingZeros().toPlainString();
            else if (v instanceof LocalDateTime t) x = t.truncatedTo(ChronoUnit.MILLIS).toString();
            else x = String.valueOf(v);
            sb.append(x.length()).append(':').append(x).append(';');
        }
    }

    private static String join(List<Long> ids) {
        return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    static Map<String, List<Long>> parse(String members) {
        Map<String, List<Long>> m = new HashMap<>();
        if (members == null || members.isBlank()) return m;
        for (String part : members.split(";")) {
            int i = part.indexOf(':');
            if (i < 0) continue;
            String body = part.substring(i + 1);
            m.put(part.substring(0, i), body.isEmpty() ? List.of()
                    : Arrays.stream(body.split(",")).map(Long::valueOf).toList());
        }
        return m;
    }
}
