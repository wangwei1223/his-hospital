package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.billing.BillingEntities.DailyClose;
import com.his.billing.BillingEntities.Invoice;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 收费日结（OPD-15）：收费员把自上次日结以来经手的收费、退费单据汇总交账。
 * <ul>
 *   <li>系统核对：各单据金额（统筹 + 个人账户 + 个人自付）与支付流水合计必须一致（差异为 0 才能交账）；</li>
 *   <li>现金与移动支付分开汇总；收费员录入实交现金，与系统现金的差额记录在日结单上（有差额须写备注）；</li>
 *   <li>移动支付退款未完成的退费单暂不纳入，完成后进入下一次日结；</li>
 *   <li>财务确认（不能确认自己的日结）。</li>
 * </ul>
 */
@Service
public class DailyCloseService {
    private final BillingMappers.DailyCloseMapper closes;
    private final BillingMappers.SettlementMapper settlements;
    private final BillingMappers.PaymentMapper payments;
    private final BillingMappers.ChargeMapper charges;
    private final BillingMappers.InvoiceMapper invoices;
    private final SeqService seq;
    private final JsonMapper json;

    public DailyCloseService(BillingMappers.DailyCloseMapper closes, BillingMappers.SettlementMapper settlements, BillingMappers.PaymentMapper payments,
                             BillingMappers.ChargeMapper charges, BillingMappers.InvoiceMapper invoices, SeqService seq, JsonMapper json) {
        this.closes = closes; this.settlements = settlements; this.payments = payments; this.charges = charges; this.invoices = invoices;
        this.seq = seq; this.json = json;
    }

    /** 汇总行：业务类型（REGISTER / OUTPATIENT，退费加 _REFUND 后缀）或收费类别。 */
    public record Line(String group, String key, int count, BigDecimal amount) {}

    public record Summary(LocalDateTime startAt, LocalDateTime endAt, int chargeCount, int refundCount, BigDecimal totalAmount,
                          BigDecimal discountAmount, BigDecimal fundPay, BigDecimal acctPay, BigDecimal selfPay, BigDecimal cashAmount,
                          BigDecimal mobileAmount, BigDecimal paymentTotal, BigDecimal diff, int invoiceCount, int redCount, int invoiceFailed,
                          int pendingSettlements, int pendingRefunds, List<Line> lines, List<Long> settlementIds) {}

    public record SubmitForm(BigDecimal cashHanded, String remark) {}

    public record CloseVO(Long id, String closeNo, Long cashierId, String cashierName, LocalDateTime startAt, LocalDateTime endAt, int chargeCount,
                          int refundCount, BigDecimal totalAmount, BigDecimal discountAmount, BigDecimal fundPay, BigDecimal acctPay,
                          BigDecimal cashAmount, BigDecimal mobileAmount, BigDecimal cashHanded, BigDecimal cashDiff, int invoiceCount, int redCount,
                          String status, String confirmedName, LocalDateTime confirmedAt, String remark, List<Line> lines) {}

    // ------------------------------------------------------------------ 预览 / 交账

    /** 当前用户未日结的单据汇总（不保存）。 */
    public Summary preview() { return summarize(CurrentUser.get().userId()); }

    private Summary summarize(Long cashierId) {
        List<Settlement> list = settlements.selectList(new LambdaQueryWrapper<Settlement>().eq(Settlement::getCashierId, cashierId)
                .isNull(Settlement::getDailyCloseId)
                .and(w -> w.eq(Settlement::getKind, Settlement.CHARGE).isNotNull(Settlement::getSettledAt)
                        .or().eq(Settlement::getKind, Settlement.REFUND).eq(Settlement::getStatus, Settlement.SETTLED))
                .orderByAsc(Settlement::getSettledAt));
        BigDecimal total = BigDecimal.ZERO, disc = BigDecimal.ZERO, fund = BigDecimal.ZERO, acct = BigDecimal.ZERO, self = BigDecimal.ZERO;
        int nCharge = 0, nRefund = 0;
        LocalDateTime start = null;
        Map<String, Line> byBiz = new TreeMap<>();
        for (Settlement s : list) {
            boolean refund = Settlement.REFUND.equals(s.getKind());
            if (refund) nRefund++; else nCharge++;
            total = total.add(s.getTotalAmount()); disc = disc.add(s.getDiscountAmount());
            fund = fund.add(s.getFundPay()); acct = acct.add(s.getAcctPay()); self = self.add(s.getSelfPay());
            if (s.getSettledAt() != null && (start == null || s.getSettledAt().isBefore(start))) start = s.getSettledAt();
            String key = s.getBizType() + (refund ? "_REFUND" : "");
            Line l = byBiz.get(key);
            byBiz.put(key, new Line("BIZ", key, (l == null ? 0 : l.count()) + 1,
                    (l == null ? BigDecimal.ZERO : l.amount()).add(s.getTotalAmount().subtract(s.getDiscountAmount()))));
        }
        List<Long> ids = list.stream().map(Settlement::getId).toList();
        BigDecimal cash = BigDecimal.ZERO, mobile = BigDecimal.ZERO, payTotal = BigDecimal.ZERO;
        Map<String, Line> byMethod = new TreeMap<>();
        if (!ids.isEmpty()) {
            for (Payment p : payments.selectList(new LambdaQueryWrapper<Payment>().in(Payment::getSettlementId, ids).eq(Payment::getStatus, Payment.SUCCESS))) {
                payTotal = payTotal.add(p.getAmount());
                if (Payment.CASH.equals(p.getMethod())) cash = cash.add(p.getAmount());
                if (Payment.MOBILE.equals(p.getMethod())) mobile = mobile.add(p.getAmount());
                Line l = byMethod.get(p.getMethod());
                byMethod.put(p.getMethod(), new Line("METHOD", p.getMethod(), (l == null ? 0 : l.count()) + 1,
                        (l == null ? BigDecimal.ZERO : l.amount()).add(p.getAmount())));
            }
        }
        // 收费类别：收费单按明细、退费单按退掉的明细（负数）
        Map<String, Line> byFee = new TreeMap<>();
        if (!ids.isEmpty()) {
            Set<Long> chargeSettle = new HashSet<>(), refundSettle = new HashSet<>();
            list.forEach(s -> (Settlement.REFUND.equals(s.getKind()) ? refundSettle : chargeSettle).add(s.getId()));
            List<Charge> rows = new ArrayList<>();
            if (!chargeSettle.isEmpty()) rows.addAll(charges.selectList(new LambdaQueryWrapper<Charge>().in(Charge::getSettlementId, chargeSettle)));
            for (Charge c : rows) addFee(byFee, c, c.getAmount());
            if (!refundSettle.isEmpty()) for (Charge c : charges.selectList(new LambdaQueryWrapper<Charge>().in(Charge::getRefundSettlementId, refundSettle)))
                addFee(byFee, c, c.getAmount().negate());
        }
        int inv = 0, red = 0, failed = 0;
        Set<Long> origIds = new HashSet<>();
        list.forEach(s -> origIds.add(Settlement.REFUND.equals(s.getKind()) ? s.getOrigSettlementId() : s.getId()));
        if (!origIds.isEmpty()) {
            for (Invoice i : invoices.selectList(new LambdaQueryWrapper<Invoice>().in(Invoice::getSettlementId, origIds))) {
                if (Invoice.FAILED.equals(i.getStatus()) || Invoice.PENDING.equals(i.getStatus())) failed++;
                else if (Invoice.RED.equals(i.getInvoiceType())) red++;
                else if (!Invoice.VOID.equals(i.getStatus())) inv++;
            }
        }
        int pendingSettle = Math.toIntExact(settlements.selectCount(new LambdaQueryWrapper<Settlement>().eq(Settlement::getCreatedBy, cashierId)
                .eq(Settlement::getKind, Settlement.CHARGE).in(Settlement::getStatus, Settlement.PENDING, Settlement.SETTLING)));
        int pendingRefund = Math.toIntExact(settlements.selectCount(new LambdaQueryWrapper<Settlement>().eq(Settlement::getCashierId, cashierId)
                .eq(Settlement::getKind, Settlement.REFUND).eq(Settlement::getStatus, Settlement.PENDING)));
        List<Line> lines = new ArrayList<>(byBiz.values());
        lines.addAll(byMethod.values());
        lines.addAll(byFee.values());
        BigDecimal due = fund.add(acct).add(self);
        return new Summary(start, LocalDateTime.now(), nCharge, nRefund, total, disc, fund, acct, self, cash, mobile, payTotal,
                payTotal.subtract(due), inv, red, failed, pendingSettle, pendingRefund, lines, ids);
    }

    private static void addFee(Map<String, Line> m, Charge c, BigDecimal amount) {
        String key = c.getFeeCategory() != null ? c.getFeeCategory() : c.getItemType();
        Line l = m.get(key);
        m.put(key, new Line("FEE", key, (l == null ? 0 : l.count()) + 1, (l == null ? BigDecimal.ZERO : l.amount()).add(amount)));
    }

    /** 交账。系统金额与支付流水有差异时不能交账；实交现金与系统现金不一致时必须写备注。 */
    @Transactional
    public CloseVO submit(SubmitForm f) {
        SessionUser u = CurrentUser.get();
        if (f.cashHanded() == null || f.cashHanded().scale() > 2) throw new BizException("billing.cashHandedRequired");
        Summary sm = summarize(u.userId());
        if (sm.settlementIds().isEmpty()) throw new BizException("billing.nothingToClose");
        if (sm.diff().signum() != 0) throw new BizException("billing.closeDiff", sm.diff());
        BigDecimal cashDiff = f.cashHanded().subtract(sm.cashAmount());
        String remark = f.remark() == null ? null : f.remark().trim();
        if (cashDiff.signum() != 0 && (remark == null || remark.isEmpty())) throw new BizException("billing.cashDiffRemark", cashDiff);
        DailyClose c = new DailyClose();
        c.setId(IdWorker.getId());
        c.setCloseNo(seq.next("DAILY_CLOSE_NO"));
        c.setCashierId(u.userId());
        c.setCashierName(u.displayName());
        c.setStartAt(sm.startAt());
        c.setEndAt(sm.endAt());
        c.setChargeCount(sm.chargeCount());
        c.setRefundCount(sm.refundCount());
        c.setTotalAmount(sm.totalAmount());
        c.setDiscountAmount(sm.discountAmount());
        c.setFundPay(sm.fundPay());
        c.setAcctPay(sm.acctPay());
        c.setCashAmount(sm.cashAmount());
        c.setMobileAmount(sm.mobileAmount());
        c.setCashHanded(f.cashHanded());
        c.setCashDiff(cashDiff);
        c.setInvoiceCount(sm.invoiceCount());
        c.setRedCount(sm.redCount());
        c.setDetail(json.writeValueAsString(sm.lines()));
        c.setStatus(DailyClose.SUBMITTED);
        c.setRemark(remark == null || remark.isEmpty() ? null : remark.length() > 200 ? remark.substring(0, 200) : remark);
        closes.insert(c);
        // 汇总之后又有新单据完成不影响：只标记汇总时的那些；被并发日结占用则整体回滚
        if (settlements.markClosed(c.getId(), sm.settlementIds()) != sm.settlementIds().size()) throw new BizException("billing.closeConflict");
        return toVO(c);
    }

    // ------------------------------------------------------------------ 确认与查询

    @Transactional
    public CloseVO confirm(Long id, String remark) {
        DailyClose c = get(id);
        SessionUser u = CurrentUser.get();
        if (u.userId().equals(c.getCashierId())) throw new BizException("billing.cannotConfirmOwn");
        if (!DailyClose.SUBMITTED.equals(c.getStatus())) throw new BizException("billing.closeConfirmed");
        c.setStatus(DailyClose.CONFIRMED);
        c.setConfirmedBy(u.userId());
        c.setConfirmedName(u.displayName());
        c.setConfirmedAt(LocalDateTime.now());
        if (closes.updateById(c) != 1) throw new BizException("error.concurrentUpdate");
        return toVO(c);
    }

    /** @param all 能看全部（财务、领导），否则只看自己的 */
    public PageResult<CloseVO> page(PageQuery q, LocalDate from, LocalDate to, String status, boolean all) {
        LambdaQueryWrapper<DailyClose> w = new LambdaQueryWrapper<DailyClose>()
                .ge(from != null, DailyClose::getEndAt, from == null ? null : from.atStartOfDay())
                .lt(to != null, DailyClose::getEndAt, to == null ? null : to.plusDays(1).atStartOfDay())
                .eq(status != null && !status.isBlank(), DailyClose::getStatus, status)
                .eq(!all, DailyClose::getCashierId, CurrentUser.get().userId())
                .orderByDesc(DailyClose::getEndAt);
        return PageResult.of(closes.selectPage(q.toPage(), w), this::toVO);
    }

    public CloseVO view(Long id, boolean all) {
        DailyClose c = get(id);
        if (!all && !CurrentUser.get().userId().equals(c.getCashierId())) throw new BizException(org.springframework.http.HttpStatus.FORBIDDEN, "error.forbidden");
        return toVO(c);
    }

    private DailyClose get(Long id) {
        DailyClose c = closes.selectById(id);
        if (c == null) throw BizException.notFound("dailyClose");
        return c;
    }

    private CloseVO toVO(DailyClose c) {
        List<Line> lines = c.getDetail() == null ? List.of() : json.readValue(c.getDetail(), new TypeReference<List<Line>>() {});
        return new CloseVO(c.getId(), c.getCloseNo(), c.getCashierId(), c.getCashierName(), c.getStartAt(), c.getEndAt(), c.getChargeCount(),
                c.getRefundCount(), c.getTotalAmount(), c.getDiscountAmount(), c.getFundPay(), c.getAcctPay(), c.getCashAmount(), c.getMobileAmount(),
                c.getCashHanded(), c.getCashDiff(), c.getInvoiceCount(), c.getRedCount(), c.getStatus(), c.getConfirmedName(), c.getConfirmedAt(),
                c.getRemark(), lines);
    }
}
