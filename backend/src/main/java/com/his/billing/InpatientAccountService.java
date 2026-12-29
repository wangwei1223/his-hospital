package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 住院账户：预交金（结算单 bizType = DEPOSIT，visitId = 住院记录 ID）与住院记账费用的汇总。
 * 住院模块通过这里取余额，不直接读收费表。
 */
@Service
public class InpatientAccountService {
    public static final String BIZ_DEPOSIT = "DEPOSIT";

    private final BillingMappers.SettlementMapper settlements;
    private final BillingMappers.ChargeMapper charges;
    private final BillingMappers.PaymentMapper payments;
    private final SettlementService settlementService;

    public InpatientAccountService(BillingMappers.SettlementMapper settlements, BillingMappers.ChargeMapper charges,
                                   BillingMappers.PaymentMapper payments, SettlementService settlementService) {
        this.settlements = settlements; this.charges = charges; this.payments = payments; this.settlementService = settlementService;
    }

    /** 押金合计（已收 − 已退 − 出院结算已冲抵）、记账费用合计（未结算、未作废）、余额 = 押金 − 费用。 */
    public record Account(BigDecimal deposit, BigDecimal charges, BigDecimal balance) {
        static final Account EMPTY = new Account(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /** 一张押金收据（收款）或退押金记录（金额为负）。 */
    public record DepositVO(Long id, String settleNo, String kind, Long origSettlementId, String status, BigDecimal amount,
                            String payMethod, String cashierName, LocalDateTime settledAt, LocalDateTime createdAt, boolean refunded,
                            String remark, String payChannel) {}

    public Account account(Long admissionId) {
        return accounts(List.of(admissionId)).getOrDefault(admissionId, Account.EMPTY);
    }

    public Map<Long, Account> accounts(Collection<Long> admissionIds) {
        Map<Long, Account> out = new HashMap<>();
        if (admissionIds == null || admissionIds.isEmpty()) return out;
        Map<Long, BigDecimal> dep = new HashMap<>(), chg = new HashMap<>();
        for (Settlement s : settlements.selectList(new LambdaQueryWrapper<Settlement>()
                .eq(Settlement::getBizType, BIZ_DEPOSIT).in(Settlement::getVisitId, admissionIds))) {
            if (counts(s)) dep.merge(s.getVisitId(), s.getSelfPay(), BigDecimal::add);
        }
        consumed(admissionIds).forEach((id, v) -> dep.merge(id, v.negate(), BigDecimal::add));
        for (Charge c : charges.selectList(new LambdaQueryWrapper<Charge>().in(Charge::getVisitId, admissionIds)
                .eq(Charge::getStatus, Charge.UNPAID))) {
            chg.merge(c.getVisitId(), c.getAmount(), BigDecimal::add);
        }
        for (Long id : admissionIds) {
            BigDecimal d = dep.getOrDefault(id, BigDecimal.ZERO), c = chg.getOrDefault(id, BigDecimal.ZERO);
            out.put(id, new Account(d, c, d.subtract(c)));
        }
        return out;
    }

    /**
     * 出院结算用掉的押金：已完成的出院结算单（及其撤销冲销单）上"押金"方式的支付合计。
     * 结算单 S 冲抵全部可用押金 D（多出的当场退给患者，记在 S 的现金 / 移动支付负数上）；
     * 撤销单 R 记押金 −自付，即患者为这次结算付出的钱全部回到押金账户。
     */
    public Map<Long, BigDecimal> consumed(Collection<Long> admissionIds) {
        Map<Long, BigDecimal> out = new HashMap<>();
        List<Settlement> ss = settlements.selectList(new LambdaQueryWrapper<Settlement>().eq(Settlement::getBizType, SettlementService.BIZ_INPATIENT)
                .in(Settlement::getVisitId, admissionIds).in(Settlement::getStatus, Settlement.SETTLED, Settlement.REFUNDING, Settlement.REFUNDED));
        if (ss.isEmpty()) return out;
        Map<Long, Long> visit = new HashMap<>();
        ss.forEach(x -> visit.put(x.getId(), x.getVisitId()));
        for (Payment p : payments.selectList(new LambdaQueryWrapper<Payment>().in(Payment::getSettlementId, visit.keySet())
                .eq(Payment::getStatus, Payment.SUCCESS).eq(Payment::getMethod, Payment.DEPOSIT))) {
            out.merge(visit.get(p.getSettlementId()), p.getAmount(), BigDecimal::add);
        }
        return out;
    }

    /** 可用于出院结算冲抵的押金 = 已收押金 − 已退 − 已冲抵。 */
    public BigDecimal availableDeposit(Long admissionId) {
        return account(admissionId).deposit();
    }

    /** 计入押金的单据：已收款的收据（含之后被退的，退款另有负数单抵消）和退款单。 */
    private static boolean counts(Settlement s) {
        if (Settlement.REFUND.equals(s.getKind())) return true;
        return Set.of(Settlement.SETTLED, Settlement.REFUNDING, Settlement.REFUNDED, Settlement.PARTIAL).contains(s.getStatus());
    }

    /** 押金收据与退款记录（按时间）。未付款的待缴单（含已取消的）不列出。 */
    public List<DepositVO> deposits(Long admissionId) {
        List<Settlement> rows = settlements.selectList(new LambdaQueryWrapper<Settlement>()
                .eq(Settlement::getBizType, BIZ_DEPOSIT).eq(Settlement::getVisitId, admissionId).orderByAsc(Settlement::getCreatedAt));
        List<DepositVO> out = new ArrayList<>();
        for (Settlement s : rows) {
            if (!counts(s)) continue;
            Payment pay = payments.selectList(new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, s.getId())
                            .in(Payment::getMethod, Payment.CASH, Payment.MOBILE).ne(Payment::getStatus, Payment.FAILED)
                            .ne(Payment::getStatus, Payment.CLOSED).orderByAsc(Payment::getCreatedAt))
                    .stream().filter(p -> Settlement.REFUND.equals(s.getKind()) || p.getAmount().signum() > 0)
                    .findFirst().orElse(null);
            out.add(new DepositVO(s.getId(), s.getSettleNo(), s.getKind(), s.getOrigSettlementId(), s.getStatus(), s.getSelfPay(),
                    pay == null ? null : pay.getMethod(), s.getCashierName(), s.getSettledAt(), s.getCreatedAt(),
                    Settlement.REFUNDED.equals(s.getStatus()), s.getRemark(), pay == null ? null : pay.getChannel()));
        }
        return out;
    }

    /** 生成押金待缴单（随后用收费接口收现金或移动支付）。 */
    public Settlement prepareDeposit(Long patientId, Long admissionId, BigDecimal amount) {
        return settlementService.prepareAmount(BIZ_DEPOSIT, patientId, admissionId, "住院预交金", amount);
    }

    /** 某张押金收据属于哪个住院记录（校验用）。 */
    public Settlement depositReceipt(Long settlementId) {
        Settlement s = settlements.selectById(settlementId);
        if (s == null || !BIZ_DEPOSIT.equals(s.getBizType()) || !Settlement.CHARGE.equals(s.getKind())) throw BizException.notFound("deposit");
        return s;
    }

    /** 退还一张押金收据（全额原路退回）。余额校验由住院模块负责。 */
    public SettlementService.SettlementVO refundDeposit(Long settlementId, String reason) {
        depositReceipt(settlementId);
        // 出院结算时已从这张收据原路退过余额的，不能再整张退
        for (Payment p : payments.selectList(new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, settlementId)
                .eq(Payment::getMethod, Payment.MOBILE).gt(Payment::getAmount, 0))) {
            if (payments.exists(new LambdaQueryWrapper<Payment>().likeRight(Payment::getOutRefundNo, "R" + p.getId() + "-")
                    .ne(Payment::getStatus, Payment.CLOSED)))
                throw new BizException("ipd.depositPartlyRefunded");
        }
        return settlementService.refund(settlementId, reason);
    }

    /** 未付款的押金待缴单（入院撤销前要取消）。 */
    public List<Long> pendingDeposits(Long admissionId) {
        return settlements.selectList(new LambdaQueryWrapper<Settlement>().eq(Settlement::getBizType, BIZ_DEPOSIT)
                        .eq(Settlement::getVisitId, admissionId).eq(Settlement::getStatus, Settlement.PENDING)
                        .eq(Settlement::getKind, Settlement.CHARGE))
                .stream().map(Settlement::getId).toList();
    }

    public void cancelSettlement(Long settlementId, String reason) { settlementService.cancel(settlementId, reason); }

    /** 该住院记录是否产生过费用（未作废的记账、已结算的费用都算）。 */
    public boolean hasCharges(Long admissionId) {
        return charges.exists(new LambdaQueryWrapper<Charge>().eq(Charge::getVisitId, admissionId).ne(Charge::getStatus, Charge.CANCELLED));
    }

    /** 除按日自动计费（床位、护理、诊查）以外是否还有费用。撤销入院时自动计费随之作废。 */
    public boolean hasChargesExceptDaily(Long admissionId) {
        return charges.exists(new LambdaQueryWrapper<Charge>().eq(Charge::getVisitId, admissionId).ne(Charge::getStatus, Charge.CANCELLED)
                .ne(Charge::getSourceType, ChargeService.SOURCE_DAY));
    }
}
