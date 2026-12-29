package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.catalog.CodeMap;
import com.his.catalog.CodeMapService;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.ext.ExtCallException;
import com.his.ext.insurance.InsuranceClient;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.dict.DictItem;
import com.his.dict.DictService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 出院结算（IPD-14、INT-01）。结算单 bizType = INPATIENT，visitId = 住院记录 ID。
 * <ul>
 *   <li>生成：挂上该住院记录全部未结算的记账费用（不重新计价）；医保患者按净额上传明细（2301）并预结算（2303）。</li>
 *   <li>收费：医保正式结算（2304）→ 冲抵全部可用押金（支付方式 DEPOSIT）→ 不足部分收现金 / 移动支付，多出部分当场退
 *       （现金，或按押金收据原路退回移动支付）。</li>
 *   <li>撤销（财务批准后）：医保撤销结算（2305）、发票红冲，生成冲销单（押金 −自付），患者付出的钱全部回到押金账户，
 *       费用回到未结算，住院记录回到"已出院待结算"。</li>
 * </ul>
 */
@Slf4j
@Service
public class InpatientSettleService {
    public static final String BIZ = SettlementService.BIZ_INPATIENT;

    private final BillingMappers.SettlementMapper settlements;
    private final BillingMappers.ChargeMapper charges;
    private final BillingMappers.PaymentMapper payments;
    private final SettlementService ss;
    private final InpatientAccountService accounts;
    private final InsuranceClient ins;
    private final CodeMapService codeMaps;
    private final DictService dict;
    private final SeqService seq;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;

    private final com.his.integrity.SealService seals;

    public InpatientSettleService(BillingMappers.SettlementMapper settlements, BillingMappers.ChargeMapper charges,
                                  BillingMappers.PaymentMapper payments, SettlementService ss, InpatientAccountService accounts,
                                  InsuranceClient ins, CodeMapService codeMaps, DictService dict, SeqService seq,
                                  ApplicationEventPublisher events, PlatformTransactionManager tm,
                                  com.his.integrity.SealService seals) {
        this.seals = seals;
        this.settlements = settlements; this.charges = charges; this.payments = payments; this.ss = ss; this.accounts = accounts;
        this.ins = ins; this.codeMaps = codeMaps; this.dict = dict; this.seq = seq; this.events = events;
        this.tx = new TransactionTemplate(tm);
    }

    /** 按收费类别汇总的一行（结算单、发票都按类别）。 */
    public record CategoryRow(String code, String name, String nameEn, int count, BigDecimal amount) {}

    /** 待结算账单：未结算费用按类别汇总，押金（已收、已冲抵、可用）。 */
    public record Bill(List<CategoryRow> categories, BigDecimal total, int count, BigDecimal deposit) {}

    // ------------------------------------------------------------------ 查询

    /** 某住院记录未结算的费用（含已挂到待缴费结算单上的）。 */
    public Bill bill(Long admissionId) {
        List<Charge> rows = charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getVisitId, admissionId).eq(Charge::getStatus, Charge.UNPAID));
        List<CategoryRow> cats = categories(rows);
        return new Bill(cats, sum(rows), rows.size(), accounts.availableDeposit(admissionId));
    }

    /**
     * 病案首页费用：本次住院有效费用（未结算 + 已结算，冲销负数行相抵）按费用类别汇总，药品另按编码汇总（判断抗菌药物用）。
     * 自付金额 = 已完成出院结算的（总额 − 统筹支付），未结算时为空。
     */
    public record FeeSummary(Map<String, BigDecimal> byCategory, Map<String, BigDecimal> drugs, BigDecimal total, BigDecimal selfPay) {}

    public FeeSummary feeSummary(Long admissionId) {
        Map<String, BigDecimal> cats = new TreeMap<>(), drugs = new TreeMap<>();
        BigDecimal total = BigDecimal.ZERO;
        for (Charge c : charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getVisitId, admissionId)
                .in(Charge::getStatus, Charge.UNPAID, Charge.PAID))) {
            if (c.getAmount() == null) continue;
            cats.merge(c.getFeeCategory() == null ? "OTHER" : c.getFeeCategory(), c.getAmount(), BigDecimal::add);
            if ("DRUG".equals(c.getItemType()) && c.getItemCode() != null) drugs.merge(c.getItemCode(), c.getAmount(), BigDecimal::add);
            total = total.add(c.getAmount());
        }
        BigDecimal self = null;
        for (Settlement s : settlements.selectList(new LambdaQueryWrapper<Settlement>().eq(Settlement::getBizType, BIZ)
                .eq(Settlement::getVisitId, admissionId).eq(Settlement::getKind, Settlement.CHARGE).eq(Settlement::getStatus, Settlement.SETTLED))) {
            BigDecimal fund = s.getFundPay() == null ? BigDecimal.ZERO : s.getFundPay();
            self = (self == null ? BigDecimal.ZERO : self).add(s.getTotalAmount().subtract(fund));
        }
        return new FeeSummary(cats, drugs, total, self);
    }

    /** 某结算单的费用按类别汇总（打印结算单用）。 */
    public List<CategoryRow> categoriesOf(Long settlementId) {
        return categories(charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getSettlementId, settlementId)));
    }

    List<CategoryRow> categories(List<Charge> rows) {
        Map<String, DictItem> dm = dict.items("FEE_CATEGORY", false).stream()
                .collect(Collectors.toMap(DictItem::getItemCode, Function.identity(), (a, b) -> a));
        Map<String, List<Charge>> by = new TreeMap<>(Comparator.comparingInt((String k) -> dm.containsKey(k) ? dm.get(k).getSortNo() : 999)
                .thenComparing(Function.identity()));
        for (Charge c : rows) by.computeIfAbsent(c.getFeeCategory() == null ? "OTHER" : c.getFeeCategory(), k -> new ArrayList<>()).add(c);
        List<CategoryRow> out = new ArrayList<>();
        by.forEach((k, list) -> {
            BigDecimal amt = sum(list);
            if (amt.signum() == 0) return;
            DictItem d = dm.get(k);
            out.add(new CategoryRow(k, d == null ? k : d.getName(), d == null ? k : d.getNameEn(),
                    (int) list.stream().filter(c -> c.getAmount().signum() > 0).count(), amt));
        });
        return out;
    }

    /** 该住院记录未完成的出院结算单（待缴费 / 结算中）。 */
    public Settlement pendingOf(Long admissionId) {
        return settlements.selectOne(new LambdaQueryWrapper<Settlement>().eq(Settlement::getBizType, BIZ).eq(Settlement::getVisitId, admissionId)
                .eq(Settlement::getKind, Settlement.CHARGE).in(Settlement::getStatus, Settlement.PENDING, Settlement.SETTLING)
                .orderByDesc(Settlement::getCreatedAt).last("LIMIT 1"));
    }

    /** 该住院记录的出院结算单与冲销单（按时间）。 */
    public List<Settlement> history(Long admissionId) {
        return settlements.selectList(new LambdaQueryWrapper<Settlement>().eq(Settlement::getBizType, BIZ).eq(Settlement::getVisitId, admissionId)
                .ne(Settlement::getStatus, Settlement.CANCELLED).orderByAsc(Settlement::getCreatedAt));
    }

    // ------------------------------------------------------------------ 生成

    /** 生成出院结算待缴费单。医保：上传明细（2301）+ 预结算（2303），失败时作废单据。 */
    public Settlement prepare(Long patientId, Long admissionId, SettlementService.InsContext insCtx) {
        if (pendingOf(admissionId) != null) throw new BizException("ips.pendingExists");
        List<Charge> rows = charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getVisitId, admissionId)
                .eq(Charge::getStatus, Charge.UNPAID).isNull(Charge::getSettlementId));
        List<Long> ids = rows.stream().map(Charge::getId).toList();
        BigDecimal total = sum(rows);
        if (total.signum() < 0) throw new BizException("ips.negativeTotal");
        List<Net> nets = net(rows);
        if (insCtx != null && nets.isEmpty()) throw new BizException("ips.noCharges");
        Settlement s = ss.newSettlement(BIZ, patientId, admissionId, "出院结算", insCtx, total);
        tx.executeWithoutResult(st -> {
            settlements.insert(s);
            if (!ids.isEmpty() && charges.attach(s.getId(), ids) != ids.size()) throw new BizException("billing.chargeNotPayable", "");
        });
        if (insCtx != null) {
            try {
                upload(s, nets);
                InsuranceClient.SettleResult r = ins.iptPreSettle(ss.settleRequest(s, false));
                tx.executeWithoutResult(st -> {
                    Settlement cur = settlements.selectById(s.getId());
                    SettlementService.applyInsAmounts(cur, r);
                    settlements.updateById(cur);
                });
            } catch (RuntimeException e) {
                ss.cancelQuietly(s.getId());
                throw e;
            }
        }
        return settlements.selectById(s.getId());
    }

    /** 同一来源明细的净额（冲销行并入原记录；净额为 0 的不上传）。 */
    private record Net(Charge first, BigDecimal qty, BigDecimal amount) {}

    private static List<Net> net(List<Charge> rows) {
        Map<String, List<Charge>> by = new LinkedHashMap<>();
        for (Charge c : rows) {
            String k = c.getSourceType() + "|" + c.getSourceId() + "|" + c.getSourceItemId() + "|" + c.getItemType() + "|" + c.getItemCode()
                    + "|" + c.getUnitPrice().stripTrailingZeros().toPlainString();
            by.computeIfAbsent(k, x -> new ArrayList<>()).add(c);
        }
        List<Net> out = new ArrayList<>();
        for (List<Charge> l : by.values()) {
            BigDecimal q = l.stream().map(Charge::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal a = sum(l);
            if (q.signum() == 0 && a.signum() == 0) continue;
            Charge f = l.stream().filter(c -> c.getQty().signum() > 0).findFirst().orElse(l.getFirst());
            out.add(new Net(f, q, a));
        }
        return out;
    }

    /** 2301 上传住院费用明细（按医保目录对照）。明细流水号用原费用明细主键。 */
    private void upload(Settlement s, List<Net> nets) {
        Map<String, List<String>> byType = new HashMap<>();
        nets.forEach(n -> byType.computeIfAbsent(n.first().getItemType(), k -> new ArrayList<>()).add(n.first().getItemCode()));
        Map<String, CodeMap> maps = new HashMap<>();
        byType.forEach((type, codes) -> codeMaps.defaults(type, codes, List.of(SettlementService.NHSA_SYSTEM.get(type)))
                .forEach((code, m) -> maps.put(type + ":" + code, m)));
        List<InsuranceClient.FeeDetail> details = new ArrayList<>();
        for (Net n : nets) {
            Charge c = n.first();
            if (n.amount().signum() < 0 || n.qty().signum() < 0) throw new BizException("ips.negativeLine", c.getItemName());
            CodeMap m = maps.get(c.getItemType() + ":" + c.getItemCode());
            if (m == null) throw new BizException("billing.noInsuranceCode", c.getItemName());
            details.add(new InsuranceClient.FeeDetail(String.valueOf(c.getId()), m.getExternalCode(), c.getItemCode(), n.qty(),
                    c.getUnitPrice(), n.amount(), null, null, c.getChargeTime()));
        }
        ins.uploadIptFees(s.getInsMdtrtId(), s.getInsPsnNo(), s.getInsChrgBchno(), details);
    }

    // ------------------------------------------------------------------ 收费

    /**
     * 收费。method：不足部分的收款方式，或多出部分的退款方式（CASH 现金 / MOBILE 移动支付原路退回押金收据）。
     */
    public SettlementService.SettlementVO pay(Long id, SettlementService.PayForm f) {
        Settlement s = ss.pending(id);
        if (!BIZ.equals(s.getBizType())) throw BizException.notFound("settlement");
        if (f == null || !Set.of(Payment.CASH, Payment.MOBILE).contains(f.method())) throw new BizException("error.validation", "method");
        if (Settlement.INSURANCE.equals(s.getSettleType()) && s.getInsSetlId() == null) {
            ss.insSettle(s, Boolean.TRUE.equals(f.acctUsed()));
            s = settlements.selectById(id);
        }
        offsetDeposit(s);
        s = settlements.selectById(id);
        BigDecimal due = s.getSelfPay().subtract(ss.paidSelf(id));
        if (due.signum() > 0) return Payment.CASH.equals(f.method()) ? ss.payCash(s, f.received()) : ss.payMobile(s, f);
        if (due.signum() < 0) refundExcess(s, due.negate(), f.method());
        return ss.complete(id);
    }

    /** 冲抵全部可用押金（每张结算单一次）。 */
    private void offsetDeposit(Settlement s) {
        tx.executeWithoutResult(st -> {
            if (payments.exists(new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, s.getId()).eq(Payment::getMethod, Payment.DEPOSIT)))
                return;
            BigDecimal avail = accounts.availableDeposit(s.getVisitId());
            if (avail.signum() > 0) ss.insertSuccess(s.getId(), Payment.DEPOSIT, avail);
        });
    }

    /** 押金多出部分退给患者：现金当面退；移动支付按押金收据原路退回（不够退的部分退现金）。 */
    private void refundExcess(Settlement s, BigDecimal amount, String method) {
        List<Payment> mobile = new ArrayList<>();
        tx.executeWithoutResult(st -> {
            BigDecimal left = amount;
            if (Payment.MOBILE.equals(method)) {
                List<Long> receipts = settlements.selectList(new LambdaQueryWrapper<Settlement>().eq(Settlement::getBizType, InpatientAccountService.BIZ_DEPOSIT)
                        .eq(Settlement::getVisitId, s.getVisitId()).eq(Settlement::getKind, Settlement.CHARGE).eq(Settlement::getStatus, Settlement.SETTLED))
                        .stream().map(Settlement::getId).toList();
                List<Payment> paid = receipts.isEmpty() ? List.of() : payments.selectList(new LambdaQueryWrapper<Payment>().in(Payment::getSettlementId, receipts)
                        .eq(Payment::getMethod, Payment.MOBILE).eq(Payment::getStatus, Payment.SUCCESS).gt(Payment::getAmount, 0)
                        .orderByDesc(Payment::getCreatedAt));
                for (Payment p : paid) {
                    if (left.signum() <= 0) break;
                    List<Payment> done = payments.selectList(new LambdaQueryWrapper<Payment>().likeRight(Payment::getOutRefundNo, "R" + p.getId())
                            .ne(Payment::getStatus, Payment.CLOSED));
                    BigDecimal refundable = p.getAmount().add(done.stream().filter(x -> x.getOutRefundNo().equals("R" + p.getId())
                            || x.getOutRefundNo().startsWith("R" + p.getId() + "-")).map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
                    if (refundable.signum() <= 0) continue;
                    BigDecimal take = left.min(refundable);
                    Payment r = ss.newPayment(s.getId(), Payment.MOBILE, take.negate());
                    r.setOutRefundNo("R" + p.getId() + "-" + (done.size() + 1));
                    r.setStatus(Payment.PENDING);
                    r.setErrorMsg(p.getOutTradeNo());
                    payments.insert(r);
                    mobile.add(r);
                    left = left.subtract(take);
                }
            }
            if (left.signum() > 0) ss.insertSuccess(s.getId(), Payment.CASH, left.negate());
        });
        for (Payment r : mobile) ss.mobileRefund(r, payments.selectById(Long.valueOf(r.getOutRefundNo().substring(1).split("-")[0])));
    }

    public SettlementService.SettlementVO cancel(Long id, String reason) {
        Settlement s = ss.pending(id);
        if (!BIZ.equals(s.getBizType())) throw BizException.notFound("settlement");
        return ss.cancel(id, reason);
    }

    // ------------------------------------------------------------------ 撤销（财务批准后由 IpUndoService 调用）

    /** 撤销出院结算：返回冲销单。 */
    SettlementService.SettlementVO undo(Long id, String reason, Long requestId) {
        Settlement orig = settlements.selectById(id);
        if (orig == null || !Settlement.CHARGE.equals(orig.getKind()) || !BIZ.equals(orig.getBizType())) throw BizException.notFound("settlement");
        if (!Settlement.SETTLED.equals(orig.getStatus())) throw new BizException("billing.notRefundable");
        if (settlements.transit(id, Settlement.SETTLED, Settlement.REFUNDING) != 1) throw new BizException("billing.busy");
        try {
            if (orig.getInsSetlId() != null) {
                ins.iptCancelSettle(orig.getInsPsnNo(), orig.getInsMdtrtId(), orig.getInsSetlId());
                try {
                    ins.cancelIptFees(orig.getInsMdtrtId(), orig.getInsPsnNo(), orig.getInsChrgBchno());
                } catch (ExtCallException e) {
                    log.warn("撤销医保住院明细失败 settleNo={}：{}", orig.getSettleNo(), e.getMessage());
                }
            }
        } catch (RuntimeException e) {
            settlements.transit(id, Settlement.REFUNDING, Settlement.SETTLED);
            throw e;
        }
        SessionUser u = CurrentUser.getOrNull();
        Settlement ref = new Settlement();
        tx.executeWithoutResult(st -> {
            // 原结算单的费用要退回未结算：改动前封签有效的，改动后按新的明细重新封签（已不一致的保持不一致）
            List<Long> intact = seals.intactBefore(com.his.integrity.SealService.SETTLEMENT, List.of(id));
            LocalDateTime now = LocalDateTime.now();
            ref.setId(IdWorker.getId());
            ref.setSettleNo(seq.next("SETTLE_NO"));
            ref.setKind(Settlement.REFUND);
            ref.setOrigSettlementId(id);
            ref.setPatientId(orig.getPatientId());
            ref.setVisitId(orig.getVisitId());
            ref.setBizType(BIZ);
            ref.setSettleType(orig.getSettleType());
            ref.setStatus(Settlement.SETTLED);
            ref.setSettledAt(now);
            ref.setTotalAmount(orig.getTotalAmount().negate());
            ref.setFundPay(orig.getFundPay().negate());
            ref.setAcctPay(orig.getAcctPay().negate());
            ref.setSelfPay(orig.getSelfPay().negate());
            ref.setDiscountAmount(orig.getDiscountAmount().negate());
            ref.setInsPsnNo(orig.getInsPsnNo());
            ref.setInsInsutype(orig.getInsInsutype());
            ref.setInsMdtrtId(orig.getInsMdtrtId());
            ref.setInsSetlId(orig.getInsSetlId());
            ref.setRemark(SettlementService.truncate(reason, 200));
            ref.setRefundRequestId(requestId);
            if (u != null) { ref.setCashierId(u.userId()); ref.setCashierName(u.displayName()); }
            settlements.insert(ref);
            ss.insertInsPayments(ref, BigDecimal.ONE);      // 金额已为负
            if (orig.getSelfPay().signum() != 0) ss.insertSuccess(ref.getId(), Payment.DEPOSIT, orig.getSelfPay().negate());
            Settlement cur = settlements.selectById(id);
            cur.setStatus(Settlement.REFUNDED);
            settlements.updateById(cur);
            // 费用回到未结算（不关联冲销单：这些费用没有退，重新结算时再收）
            for (Charge c : charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getSettlementId, id))) {
                c.setStatus(Charge.UNPAID);
                c.setSettlementId(null);
                charges.updateById(c);
            }
            seals.seal(com.his.integrity.SealService.SETTLEMENT, ref.getId());
            seals.resealAll(com.his.integrity.SealService.SETTLEMENT, intact);
            SettlementListener l = ss.listener(BIZ);
            if (l != null) l.onRefunded(cur, ref);
            events.publishEvent(new BillingEvents.SettlementRefunded(id, ref.getId(), reason));   // 发票红冲
        });
        return ss.view(ref.getId());
    }

    private static BigDecimal sum(List<Charge> rows) {
        return rows.stream().map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
