package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.catalog.CatalogServices;
import com.his.catalog.CodeMap;
import com.his.catalog.CodeMapService;
import com.his.catalog.PriceService;
import com.his.common.crypto.SmCrypto;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.ext.ExtCallException;
import com.his.ext.insurance.InsuranceClient;
import com.his.ext.payment.PaymentGateway;
import com.his.security.CurrentUser;
import com.his.security.SessionUser;
import com.his.system.service.ParamService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 收费核心：生成费用与结算单、收现金 / 移动支付、医保结算、取消与退费。
 * <p>
 * 外部接口（医保、支付）都在数据库事务之外调用；状态用条件更新抢占（PENDING→SETTLING、SETTLED→REFUNDING），
 * 同一张单不会被两个请求同时结算或退费。
 * <p>
 * 医保结算顺序：生成单据时 2204 上传明细 + 2206 预结算（显示基金、个人账户、自付金额）；收费时先 2207 正式结算，
 * 以医保返回金额为准，再收自付部分（现金或移动支付）。患者未付自付部分而取消时，撤销医保结算（2208）。
 */
@Slf4j
@Service
public class SettlementService {
    static final Map<String, String> NHSA_SYSTEM = Map.of("CHARGE", "NHSA-SERVICE", "DRUG", "NHSA-DRUG", "MATERIAL", "NHSA-MATERIAL");

    private final BillingMappers.SettlementMapper settlements;
    private final BillingMappers.ChargeMapper charges;
    private final BillingMappers.PaymentMapper payments;
    private final PriceService prices;
    private final CatalogServices.ChargeItemService chargeItems;
    private final CodeMapService codeMaps;
    private final InsuranceClient ins;
    private final PaymentGateway gateway;
    private final SeqService seq;
    private final ParamService params;
    private final SmCrypto crypto;
    private final TransactionTemplate tx;
    private final ChargeService chargeService;
    private final BillingMappers.InvoiceMapper invoices;
    private final ApplicationEventPublisher events;
    private final Map<String, SettlementListener> listeners = new HashMap<>();
    private final com.his.integrity.SealService seals;
    private com.his.audit.AuditService audit;

    @org.springframework.beans.factory.annotation.Autowired
    void setAudit(com.his.audit.AuditService audit) { this.audit = audit; }

    public SettlementService(BillingMappers.SettlementMapper settlements, BillingMappers.ChargeMapper charges,
                             BillingMappers.PaymentMapper payments, PriceService prices, CatalogServices.ChargeItemService chargeItems,
                             CodeMapService codeMaps, InsuranceClient ins, PaymentGateway gateway, SeqService seq, ParamService params,
                             SmCrypto crypto, PlatformTransactionManager tm, List<SettlementListener> listenerList,
                             ChargeService chargeService, BillingMappers.InvoiceMapper invoices, ApplicationEventPublisher events,
                             com.his.integrity.SealService seals) {
        this.seals = seals;
        this.chargeService = chargeService; this.invoices = invoices; this.events = events;
        this.settlements = settlements; this.charges = charges; this.payments = payments; this.prices = prices;
        this.chargeItems = chargeItems; this.codeMaps = codeMaps; this.ins = ins; this.gateway = gateway; this.seq = seq;
        this.params = params; this.crypto = crypto; this.tx = new TransactionTemplate(tm);
        listenerList.forEach(l -> listeners.put(l.bizType(), l));
    }

    // ------------------------------------------------------------------ 数据结构

    /** 一行收费：按收费时刻的有效价格计价。 */
    public record ChargeLine(String itemType, String itemCode, BigDecimal qty, Long orderDeptId, Long execDeptId, Long doctorId,
                             String sourceType, Long sourceId, Long sourceItemId) {}

    /** 医保就诊信息（由业务模块完成 2201 挂号后传入）。certNo 为明文，只在内存中使用，入库加密。 */
    public record InsContext(String psnNo, String insutype, String mdtrtId, String certType, String certNo) {}

    public record PrepareForm(String bizType, Long patientId, Long visitId, String subject, List<ChargeLine> lines, InsContext ins) {}

    /**
     * @param method   CASH 现金 / MOBILE 移动支付
     * @param payMode  移动支付：NATIVE 患者扫码 / MICROPAY 扫患者付款码
     * @param acctUsed 医保是否使用个人账户
     */
    public record PayForm(String method, BigDecimal received, String payMode, String authCode, Boolean acctUsed) {}

    public record ChargeVO(Long id, String itemType, String itemCode, String itemName, String spec, String unit, BigDecimal qty,
                           BigDecimal unitPrice, BigDecimal amount, String feeCategory, String status, String sourceType, Long sourceId,
                           Long refundSettlementId) {}

    public record InvoiceVO(Long id, String invoiceType, String invoiceNo, String status, BigDecimal totalAmount, LocalDateTime issuedAt,
                            String fileUrl, String errorMsg, String redReason) {}

    public record PaymentVO(Long id, String method, BigDecimal amount, BigDecimal received, BigDecimal changeAmount, String payMode,
                            String outTradeNo, String channel, String codeUrl, LocalDateTime expireAt, String status,
                            LocalDateTime paidAt, String errorMsg) {}

    public record SettlementVO(Long id, String settleNo, String kind, Long origSettlementId, Long patientId, Long visitId, String bizType,
                               String settleType, String status, BigDecimal totalAmount, BigDecimal fundPay, BigDecimal acctPay,
                               BigDecimal selfPay, BigDecimal discountAmount, BigDecimal paidSelf, String cashierName,
                               LocalDateTime settledAt, boolean insSettled, String remark, List<ChargeVO> charges,
                               List<PaymentVO> payments, BigDecimal discountRate, String discountAuthName, String discountReason,
                               Long dailyCloseId, List<InvoiceVO> invoices) {}

    // ------------------------------------------------------------------ 生成待缴费单

    /** 计价、生成费用明细和待缴费结算单；医保单据同时上传明细并预结算。 */
    public Settlement prepare(PrepareForm f) {
        if (f.lines() == null || f.lines().isEmpty()) throw new BizException("error.validation", "lines");
        LocalDateTime now = LocalDateTime.now();
        List<Charge> rows = new ArrayList<>();
        for (ChargeLine l : f.lines()) rows.add(price(l, f, now));
        BigDecimal total = rows.stream().map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        Settlement s = newSettlement(f.bizType(), f.patientId(), f.visitId(), f.subject(), f.ins(), total);
        rows.forEach(c -> c.setSettlementId(s.getId()));
        tx.executeWithoutResult(st -> {
            settlements.insert(s);
            rows.forEach(charges::insert);
        });
        return afterPrepare(s, rows, f.ins() != null);
    }

    /**
     * 按金额生成待缴费单（没有费用明细），用于住院预交金等"先收钱、后记账"的业务。只支持自费方式收取。
     * 收费、取消、退费与普通结算单相同（原路退回），但不开发票（见 {@link #NO_INVOICE}）。
     */
    public Settlement prepareAmount(String bizType, Long patientId, Long visitId, String subject, BigDecimal amount) {
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2) throw new BizException("error.validation", "amount");
        Settlement s = newSettlement(bizType, patientId, visitId, subject, null, amount);
        settlements.insert(s);
        return settlements.selectById(s.getId());
    }

    /** 不开发票的业务类型：住院预交金只出收据，出院结算时统一开票。 */
    public static final Set<String> NO_INVOICE = Set.of("DEPOSIT");
    /** 住院结算（出院结算）。 */
    public static final String BIZ_INPATIENT = "INPATIENT";

    Settlement newSettlement(String bizType, Long patientId, Long visitId, String subject, InsContext ins, BigDecimal total) {
        Settlement s = new Settlement();
        s.setId(IdWorker.getId());
        s.setSettleNo(seq.next("SETTLE_NO"));
        s.setKind(Settlement.CHARGE);
        s.setPatientId(patientId);
        s.setVisitId(visitId);
        s.setBizType(bizType);
        s.setSettleType(ins == null ? Settlement.SELF : Settlement.INSURANCE);
        s.setStatus(Settlement.PENDING);
        s.setTotalAmount(total);
        s.setFundPay(BigDecimal.ZERO);
        s.setAcctPay(BigDecimal.ZERO);
        s.setSelfPay(total);
        s.setDiscountAmount(BigDecimal.ZERO);
        s.setRemark(subject);
        if (ins != null) {
            s.setInsPsnNo(ins.psnNo());
            s.setInsInsutype(ins.insutype());
            s.setInsMdtrtId(ins.mdtrtId());
            s.setInsCertType(ins.certType());
            s.setInsCertNoEnc(crypto.encrypt(ins.certNo()));
            s.setInsChrgBchno("B" + s.getSettleNo());
        }
        return s;
    }

    private Settlement afterPrepare(Settlement s, List<Charge> rows, boolean insurance) {
        if (insurance) {
            try {
                insPreSettle(s, rows, false);
            } catch (RuntimeException e) {
                // 医保预结算失败：作废刚生成的单据（含撤销已上传的明细），由业务方决定改自费或重试
                cancelQuietly(s.getId());
                throw e;
            }
        }
        return settlements.selectById(s.getId());
    }

    /**
     * 门诊收费 / 诊间结算：把医生开单产生的未缴费明细按当前有效价格重新计价，挂到新的待缴费结算单上。
     * 明细用条件更新抢占，同一明细不会被两个收费员同时收取；结算单取消后明细回到未缴费，可再次收取。
     */
    public Settlement prepareCharges(String bizType, Long patientId, Long visitId, Collection<Long> chargeIds, InsContext ins, String subject) {
        Set<Long> ids = chargeIds == null ? Set.of() : new LinkedHashSet<>(chargeIds);
        if (ids.isEmpty()) throw new BizException("error.validation", "chargeIds");
        List<Charge> rows = charges.selectByIds(ids);
        if (rows.size() != ids.size()) throw BizException.notFound("charge");
        for (Charge c : rows) {
            if (!c.getPatientId().equals(patientId) || !Objects.equals(c.getVisitId(), visitId)) throw new BizException("billing.chargeMismatch");
            if (!Charge.UNPAID.equals(c.getStatus()) || c.getSettlementId() != null) throw new BizException("billing.chargeNotPayable", c.getItemName());
        }
        LocalDateTime now = LocalDateTime.now();
        Settlement s = newSettlement(bizType, patientId, visitId, subject, ins, BigDecimal.ZERO);
        List<Charge> priced = new ArrayList<>();
        tx.executeWithoutResult(st -> {
            settlements.insert(s);
            if (charges.attach(s.getId(), ids) != ids.size()) throw new BizException("billing.chargeNotPayable", "");
            BigDecimal total = BigDecimal.ZERO;
            for (Long id : ids) {
                Charge c = charges.selectById(id);
                Charge q = chargeService.price(new ChargeLine(c.getItemType(), c.getItemCode(), c.getQty(), c.getOrderDeptId(), c.getExecDeptId(),
                        c.getDoctorId(), c.getSourceType(), c.getSourceId(), c.getSourceItemId()), patientId, visitId, now);
                c.setUnitPrice(q.getUnitPrice());
                c.setAmount(q.getAmount());
                c.setPriceId(q.getPriceId());
                c.setChargeTime(now);
                if (charges.updateById(c) != 1) throw new BizException("error.concurrentUpdate");
                total = total.add(c.getAmount());
                priced.add(c);
            }
            s.setTotalAmount(total);
            s.setSelfPay(total);
            Settlement cur = settlements.selectById(s.getId());
            cur.setTotalAmount(total);
            cur.setSelfPay(total);
            settlements.updateById(cur);
        });
        return afterPrepare(settlements.selectById(s.getId()), priced, ins != null);
    }

    /**
     * 折扣（自费单据、收款前）。rate = 1 取消折扣。权限与额度由调用方校验（收费员上限、主管授权）。
     */
    public SettlementVO discount(Long id, BigDecimal rate, String reason, Long authId, String authName) {
        Settlement s = pending(id);
        if (!Settlement.SELF.equals(s.getSettleType())) throw new BizException("billing.discountSelfOnly");
        if (paidSelf(id).signum() != 0 || !pendingMobile(id).isEmpty()) throw new BizException("billing.discountAfterPay");
        if (rate == null || rate.signum() <= 0 || rate.compareTo(BigDecimal.ONE) > 0 || rate.scale() > 4) throw new BizException("error.validation", "rate");
        boolean none = rate.compareTo(BigDecimal.ONE) == 0;
        if (!none && (reason == null || reason.isBlank())) throw new BizException("billing.discountReasonRequired");
        BigDecimal pay = s.getTotalAmount().multiply(rate).setScale(2, RoundingMode.HALF_UP);
        s.setDiscountRate(none ? null : rate);
        s.setDiscountAmount(s.getTotalAmount().subtract(pay));
        s.setSelfPay(pay);
        s.setDiscountAuthId(none ? null : authId);
        s.setDiscountAuthName(none ? null : authName);
        s.setDiscountReason(none ? null : truncate(reason.trim(), 200));
        if (settlements.updateById(s) != 1) throw new BizException("error.concurrentUpdate");
        return view(id);
    }

    private Charge price(ChargeLine l, PrepareForm f, LocalDateTime now) {
        return chargeService.price(l, f.patientId(), f.visitId(), now);
    }

    /** 2204 上传明细（首次）+ 2206 预结算，把医保分担金额写回结算单。 */
    private void insPreSettle(Settlement s, List<Charge> rows, boolean acctUsed) {
        if (rows != null) uploadFees(s, rows, s.getInsChrgBchno());
        InsuranceClient.SettleResult r = ins.preSettle(settleRequest(s, acctUsed));
        tx.executeWithoutResult(st -> {
            Settlement cur = settlements.selectById(s.getId());
            applyInsAmounts(cur, r);
            settlements.updateById(cur);
        });
    }

    /** 2204 上传费用明细（按医保目录编码对照）。 */
    private void uploadFees(Settlement s, List<Charge> rows, String bchno) {
        {
            Map<String, List<String>> byType = new HashMap<>();
            rows.forEach(c -> byType.computeIfAbsent(c.getItemType(), k -> new ArrayList<>()).add(c.getItemCode()));
            Map<String, CodeMap> maps = new HashMap<>();
            byType.forEach((type, codes) -> codeMaps.defaults(type, codes, List.of(NHSA_SYSTEM.get(type)))
                    .forEach((code, m) -> maps.put(type + ":" + code, m)));
            List<InsuranceClient.FeeDetail> details = new ArrayList<>();
            // 明细流水号用费用明细主键：同一医保就诊（挂号 + 多次门诊收费）内唯一，部分退费重传时保持不变
            for (Charge c : rows) {
                CodeMap m = maps.get(c.getItemType() + ":" + c.getItemCode());
                if (m == null) throw new BizException("billing.noInsuranceCode", c.getItemName());
                details.add(new InsuranceClient.FeeDetail(String.valueOf(c.getId()), m.getExternalCode(), c.getItemCode(), c.getQty(),
                        c.getUnitPrice(), c.getAmount(), null, null, c.getChargeTime()));
            }
            ins.uploadFees(s.getInsMdtrtId(), s.getInsPsnNo(), bchno, details);
        }
    }

    /** 重新预结算（收费员切换"使用个人账户"时，显示准确的个人账户与现金金额）。 */
    public SettlementVO preSettle(Long id, boolean acctUsed) {
        Settlement s = pending(id);
        if (!Settlement.INSURANCE.equals(s.getSettleType()) || s.getInsSetlId() != null) throw new BizException("billing.notPending");
        insPreSettle(s, null, acctUsed);
        return view(id);
    }

    InsuranceClient.SettleRequest settleRequest(Settlement s, boolean acctUsed) {
        return new InsuranceClient.SettleRequest(s.getInsPsnNo(), s.getInsMdtrtId(), s.getInsChrgBchno(), s.getInsCertType(),
                crypto.decrypt(s.getInsCertNoEnc()), s.getInsInsutype(), s.getTotalAmount(), acctUsed);
    }

    static void applyInsAmounts(Settlement s, InsuranceClient.SettleResult r) {
        s.setFundPay(nz(r.fundPaySumamt()));
        s.setAcctPay(nz(r.acctPay()));
        s.setSelfPay(nz(r.psnCashPay()));
    }

    // ------------------------------------------------------------------ 收费

    /**
     * 收费。医保单据先完成 2207 正式结算；之后收自付部分：现金当场完成；移动支付扫码返回二维码，
     * 付款码可能需要患者输密码，结果通过 {@link #refresh} 轮询或支付通知完成。
     */
    public SettlementVO pay(Long id, PayForm f) {
        Settlement s = pending(id);
        if (BIZ_INPATIENT.equals(s.getBizType())) throw new BizException("billing.useInpatientSettle");
        if (f == null || !Set.of(Payment.CASH, Payment.MOBILE).contains(f.method())) throw new BizException("error.validation", "method");
        if (Settlement.INSURANCE.equals(s.getSettleType()) && s.getInsSetlId() == null) {
            insSettle(s, Boolean.TRUE.equals(f.acctUsed()));
            s = settlements.selectById(id);
        }
        // 已有成功的移动支付（通知先到、或二次点击）则直接完成
        if (paidSelf(id).compareTo(s.getSelfPay()) >= 0) return complete(id);
        if (Payment.CASH.equals(f.method())) return payCash(s, f.received());
        return payMobile(s, f);
    }

    /** 2207 正式结算。超时等结果未知时用 5203 查询确认，避免重复结算。 */
    void insSettle(Settlement s, boolean acctUsed) {
        if (settlements.transit(s.getId(), Settlement.PENDING, Settlement.SETTLING) != 1) throw new BizException("billing.busy");
        InsuranceClient.SettleResult r;
        try {
            try {
                r = BIZ_INPATIENT.equals(s.getBizType()) ? ins.iptSettle(settleRequest(s, acctUsed)) : ins.settle(settleRequest(s, acctUsed));
            } catch (ExtCallException e) {
                if (!e.isUncertain()) throw e;
                r = ins.querySettlement(s.getInsPsnNo(), s.getInsMdtrtId(), null);
                if (r == null || r.setlId() == null || r.medfeeSumamt() == null || r.medfeeSumamt().compareTo(s.getTotalAmount()) != 0) throw e;
            }
        } catch (RuntimeException e) {
            settlements.transit(s.getId(), Settlement.SETTLING, Settlement.PENDING);
            throw e;
        }
        InsuranceClient.SettleResult res = r;
        tx.executeWithoutResult(st -> {
            Settlement cur = settlements.selectById(s.getId());
            applyInsAmounts(cur, res);
            cur.setInsSetlId(res.setlId());
            cur.setStatus(Settlement.PENDING);
            settlements.updateById(cur);
        });
    }

    SettlementVO payCash(Settlement s, BigDecimal received) {
        BigDecimal due = s.getSelfPay().subtract(paidSelf(s.getId()));
        if (received == null || received.scale() > 2 || received.compareTo(due) < 0) throw new BizException("billing.cashNotEnough", due);
        closePendingMobile(s.getId());
        // 关单时发现已付款则不再收现金
        if (paidSelf(s.getId()).compareTo(s.getSelfPay()) >= 0) return complete(s.getId());
        Payment p = newPayment(s.getId(), Payment.CASH, due);
        p.setReceived(received);
        p.setChangeAmount(received.subtract(due));
        p.setStatus(Payment.SUCCESS);
        p.setPaidAt(LocalDateTime.now());
        payments.insert(p);
        return complete(s.getId());
    }

    SettlementVO payMobile(Settlement s, PayForm f) {
        BigDecimal due = s.getSelfPay().subtract(paidSelf(s.getId()));
        boolean micropay = Payment.MICROPAY.equals(f.payMode());
        if (micropay && (f.authCode() == null || !f.authCode().trim().matches("\\d{16,24}"))) throw new BizException("billing.authCodeInvalid");
        closePendingMobile(s.getId());
        if (paidSelf(s.getId()).compareTo(s.getSelfPay()) >= 0) return complete(s.getId());
        int expire = params.getInt("bil.payExpireMinutes", 5);
        Payment p = newPayment(s.getId(), Payment.MOBILE, due);
        p.setPayMode(micropay ? Payment.MICROPAY : Payment.NATIVE);
        p.setOutTradeNo("P" + s.getSettleNo().replaceAll("\\D", "") + String.format("%04d", payments.selectCount(
                new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, s.getId())) + 1));
        p.setStatus(Payment.PENDING);
        p.setExpireAt(LocalDateTime.now().plusMinutes(expire));
        payments.insert(p);
        String subject = s.getRemark() == null ? "门诊收费" : s.getRemark();
        PaymentGateway.PayOrder o;
        try {
            o = micropay ? gateway.micropay(p.getOutTradeNo(), due, subject, f.authCode().trim())
                    : gateway.nativePay(p.getOutTradeNo(), due, subject, expire);
        } catch (ExtCallException e) {
            if (e.isUncertain()) return refresh(s.getId());     // 结果未知：保持待支付，轮询确认
            markPayment(p.getId(), Payment.FAILED, null, e.getErrMsg());
            throw e;
        }
        return applyOrder(p.getId(), o);
    }

    /** 根据支付平台返回的订单状态更新支付记录；支付成功且已付清则完成结算。 */
    private SettlementVO applyOrder(Long paymentId, PaymentGateway.PayOrder o) {
        Payment p = payments.selectById(paymentId);
        switch (o.state()) {
            case "SUCCESS", "REFUND" -> {
                return onMobilePaid(p.getOutTradeNo(), o.tradeNo(), o.channel(), o.amount(), o.paidAt());
            }
            case "PAYERROR", "CLOSED" -> markPayment(paymentId, "CLOSED".equals(o.state()) ? Payment.CLOSED : Payment.FAILED, null,
                    "CLOSED".equals(o.state()) ? null : "PAYERROR");
            default -> {
                if (o.codeUrl() != null && p.getCodeUrl() == null) {
                    p.setCodeUrl(o.codeUrl());
                    p.setChannel(o.channel());
                    payments.updateById(p);
                }
            }
        }
        return view(p.getSettlementId());
    }

    /** 移动支付成功（轮询或通知）。幂等。 */
    SettlementVO onMobilePaid(String outTradeNo, String tradeNo, String channel, BigDecimal amount, LocalDateTime paidAt) {
        Payment p = payments.selectOne(new LambdaQueryWrapper<Payment>().eq(Payment::getOutTradeNo, outTradeNo));
        if (p == null) throw new BizException("billing.paymentNotFound", outTradeNo);
        if (amount != null && amount.compareTo(p.getAmount()) != 0) {
            log.error("支付金额与订单不符 outTradeNo={} expected={} actual={}", outTradeNo, p.getAmount(), amount);
            throw new BizException("billing.amountMismatch");
        }
        if (!Payment.SUCCESS.equals(p.getStatus())) {
            p.setStatus(Payment.SUCCESS);
            p.setTradeNo(tradeNo);
            if (channel != null) p.setChannel(channel);
            p.setPaidAt(paidAt == null ? LocalDateTime.now() : paidAt);
            p.setErrorMsg(null);
            payments.updateById(p);
        }
        Settlement s = settlements.selectById(p.getSettlementId());
        if (Settlement.PENDING.equals(s.getStatus()) && paidSelf(s.getId()).compareTo(s.getSelfPay()) >= 0
                && (!Settlement.INSURANCE.equals(s.getSettleType()) || s.getInsSetlId() != null)) {
            return complete(s.getId());
        }
        if (Settlement.CANCELLED.equals(s.getStatus())) {
            // 单据已取消（超时）后才付款成功：原路退回
            log.warn("已取消的结算单收到支付，自动退款 settleNo={} outTradeNo={}", s.getSettleNo(), outTradeNo);
            refundStrayPayment(p);
        }
        return view(s.getId());
    }

    /** 查询待支付的移动支付结果（前端轮询）。 */
    public SettlementVO refresh(Long id) {
        for (Payment p : pendingMobile(id)) {
            try {
                applyOrder(p.getId(), gateway.query(p.getOutTradeNo()));
            } catch (ExtCallException e) {
                log.warn("查询支付结果失败 outTradeNo={}：{}", p.getOutTradeNo(), e.getMessage());
            }
        }
        return view(id);
    }

    /** 结算完成：费用置已缴、记医保支付明细、通知业务模块。 */
    SettlementVO complete(Long id) {
        SessionUser u = CurrentUser.getOrNull();
        String[] done = {null};
        tx.executeWithoutResult(st -> {
            Settlement s = settlements.selectById(id);
            if (!Settlement.PENDING.equals(s.getStatus())) return;
            if (settlements.transit(id, Settlement.PENDING, Settlement.SETTLED) != 1) return;
            s = settlements.selectById(id);
            s.setSettledAt(LocalDateTime.now());
            // 支付通知、定时任务等无登录用户的线程完成时，收费员记为开单人
            if (u != null) { s.setCashierId(u.userId()); s.setCashierName(u.displayName()); }
            else if (s.getCashierId() == null) s.setCashierId(s.getCreatedBy());
            settlements.updateById(s);
            for (Charge c : charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getSettlementId, id))) {
                c.setStatus(Charge.PAID);
                charges.updateById(c);
            }
            insertInsPayments(s, BigDecimal.ONE);
            seals.seal(com.his.integrity.SealService.SETTLEMENT, id);   // 防篡改封签：表头 + 费用 + 支付
            done[0] = s.getSettleNo() + " " + s.getBizType() + " " + s.getTotalAmount();
            SettlementListener l = listeners.get(s.getBizType());
            if (l != null) l.onSettled(s);
            events.publishEvent(new BillingEvents.SettlementCompleted(id));
        });
        // 结算完成可能发生在收费员操作、支付回调、轮询或定时任务里，统一在事务提交后记审计
        if (done[0] != null) audit.record("SETTLE_COMPLETE", "BILLING", "SETTLEMENT", String.valueOf(id), done[0], true, null);
        return view(id);
    }

    void insertInsPayments(Settlement s, BigDecimal sign) {
        if (s.getFundPay().signum() != 0) insertSuccess(s.getId(), Payment.INS_FUND, s.getFundPay().multiply(sign));
        if (s.getAcctPay().signum() != 0) insertSuccess(s.getId(), Payment.INS_ACCT, s.getAcctPay().multiply(sign));
    }

    void insertSuccess(Long settlementId, String method, BigDecimal amount) {
        Payment p = newPayment(settlementId, method, amount);
        p.setStatus(Payment.SUCCESS);
        p.setPaidAt(LocalDateTime.now());
        payments.insert(p);
    }

    // ------------------------------------------------------------------ 取消（未完成的单据）

    /** 取消待缴费单：关闭未付订单、退回已付部分、撤销医保结算与明细，通知业务模块。 */
    public SettlementVO cancel(Long id, String reason) {
        Settlement s = pending(id);
        closePendingMobile(id);
        s = settlements.selectById(id);
        if (!Settlement.PENDING.equals(s.getStatus())) return view(id);      // 关单时发现已付清，已完成结算
        boolean ipt = BIZ_INPATIENT.equals(s.getBizType());
        if (s.getInsSetlId() != null) {
            if (ipt) ins.iptCancelSettle(s.getInsPsnNo(), s.getInsMdtrtId(), s.getInsSetlId());
            else ins.cancelSettle(s.getInsPsnNo(), s.getInsMdtrtId(), s.getInsSetlId());
        }
        if (Settlement.INSURANCE.equals(s.getSettleType())) {
            try {
                if (ipt) ins.cancelIptFees(s.getInsMdtrtId(), s.getInsPsnNo(), s.getInsChrgBchno());
                else ins.cancelFees(s.getInsMdtrtId(), s.getInsPsnNo(), s.getInsChrgBchno());
            } catch (ExtCallException e) {
                log.warn("撤销医保明细失败 settleNo={}：{}", s.getSettleNo(), e.getMessage());
            }
        }
        if (settlements.transit(id, Settlement.PENDING, Settlement.CANCELLED) != 1) throw new BizException("billing.busy");
        for (Payment p : payments.selectList(new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, id).eq(Payment::getStatus, Payment.SUCCESS))) {
            refundStrayPayment(p);
        }
        tx.executeWithoutResult(st -> {
            Settlement cur = settlements.selectById(id);
            cur.setInsSetlId(null);
            if (reason != null) cur.setRemark(truncate(reason, 200));
            settlements.updateById(cur);
            for (Charge c : charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getSettlementId, id))) {
                if (ipt || ChargeService.SOURCE_RX.equals(c.getSourceType()) || ChargeService.SOURCE_REQ.equals(c.getSourceType())) {
                    // 医嘱产生的费用（含住院记账）：单据还在，回到未缴费，可以重新收取
                    c.setSettlementId(null);
                    c.setStatus(Charge.UNPAID);
                } else {
                    c.setStatus(Charge.CANCELLED);
                }
                charges.updateById(c);
            }
            SettlementListener l = listeners.get(cur.getBizType());
            if (l != null) l.onCancelled(cur);
        });
        return view(id);
    }

    void cancelQuietly(Long id) {
        try { cancel(id, null); } catch (RuntimeException e) { log.warn("作废结算单失败 id={}：{}", id, e.getMessage()); }
    }

    /** 单据未完成时已收的钱原路退回：现金记一笔负数（当面退还），移动支付走退款。 */
    private void refundStrayPayment(Payment p) {
        if (p.getAmount().signum() <= 0) return;
        if (payments.exists(new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, p.getSettlementId())
                .eq(Payment::getOutRefundNo, "R" + p.getId()))) return;
        Payment r = newPayment(p.getSettlementId(), p.getMethod(), p.getAmount().negate());
        r.setOutRefundNo("R" + p.getId());
        r.setOutTradeNo(null);
        if (Payment.MOBILE.equals(p.getMethod())) {
            r.setStatus(Payment.PENDING);
            r.setErrorMsg(p.getOutTradeNo());
            payments.insert(r);
            mobileRefund(r, p);
        } else {
            r.setStatus(Payment.SUCCESS);
            r.setPaidAt(LocalDateTime.now());
            payments.insert(r);
        }
    }

    // ------------------------------------------------------------------ 退费（已结算的单据）

    /**
     * 全额退费：撤销医保结算（2208）→ 生成退费单（负数）→ 原路退款。业务数据立即按已退处理；
     * 移动支付退款失败时退费单保持"退款未完成"，可调用 {@link #retryRefund} 重试。
     */
    public SettlementVO refund(Long id, String reason) { return refund(id, reason, null); }

    private SettlementVO refund(Long id, String reason, Long requestId) {
        Settlement orig = settlements.selectById(id);
        if (orig == null || !Settlement.CHARGE.equals(orig.getKind())) throw BizException.notFound("settlement");
        if (!Settlement.SETTLED.equals(orig.getStatus())) throw new BizException("billing.notRefundable");
        if (settlements.transit(id, Settlement.SETTLED, Settlement.REFUNDING) != 1) throw new BizException("billing.busy");
        try {
            if (orig.getInsSetlId() != null) {
                ins.cancelSettle(orig.getInsPsnNo(), orig.getInsMdtrtId(), orig.getInsSetlId());
                try {
                    ins.cancelFees(orig.getInsMdtrtId(), orig.getInsPsnNo(), orig.getInsChrgBchno());
                } catch (ExtCallException e) {
                    log.warn("撤销医保明细失败 settleNo={}：{}", orig.getSettleNo(), e.getMessage());
                }
            }
        } catch (RuntimeException e) {
            settlements.transit(id, Settlement.REFUNDING, Settlement.SETTLED);
            throw e;
        }
        SessionUser u = CurrentUser.getOrNull();
        Settlement ref = new Settlement();
        tx.executeWithoutResult(st -> {
            ref.setId(IdWorker.getId());
            ref.setSettleNo(seq.next("SETTLE_NO"));
            ref.setKind(Settlement.REFUND);
            ref.setOrigSettlementId(id);
            ref.setPatientId(orig.getPatientId());
            ref.setVisitId(orig.getVisitId());
            ref.setBizType(orig.getBizType());
            ref.setSettleType(orig.getSettleType());
            ref.setStatus(Settlement.PENDING);
            ref.setTotalAmount(orig.getTotalAmount().negate());
            ref.setFundPay(orig.getFundPay().negate());
            ref.setAcctPay(orig.getAcctPay().negate());
            ref.setSelfPay(orig.getSelfPay().negate());
            ref.setDiscountAmount(orig.getDiscountAmount().negate());
            ref.setInsPsnNo(orig.getInsPsnNo());
            ref.setInsInsutype(orig.getInsInsutype());
            ref.setInsMdtrtId(orig.getInsMdtrtId());
            ref.setInsSetlId(orig.getInsSetlId());
            ref.setRemark(truncate(reason, 200));
            ref.setRefundRequestId(requestId);
            if (u != null) { ref.setCashierId(u.userId()); ref.setCashierName(u.displayName()); }
            settlements.insert(ref);
            insertInsPayments(ref, BigDecimal.ONE);     // 金额已为负
            for (Payment p : payments.selectList(new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, id)
                    .eq(Payment::getStatus, Payment.SUCCESS).in(Payment::getMethod, Payment.CASH, Payment.MOBILE))) {
                if (p.getAmount().signum() <= 0) continue;
                Payment r = newPayment(ref.getId(), p.getMethod(), p.getAmount().negate());
                r.setOutRefundNo("R" + p.getId());
                if (Payment.MOBILE.equals(p.getMethod())) {
                    r.setStatus(Payment.PENDING);
                    r.setErrorMsg(p.getOutTradeNo());     // 待退款时暂存原订单号，退款成功后清空
                } else {
                    r.setStatus(Payment.SUCCESS);
                    r.setPaidAt(LocalDateTime.now());
                }
                payments.insert(r);
            }
            Settlement cur = settlements.selectById(id);
            cur.setStatus(Settlement.REFUNDED);
            settlements.updateById(cur);
            for (Charge c : charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getSettlementId, id))) {
                c.setStatus(Charge.REFUNDED);
                c.setRefundSettlementId(ref.getId());
                charges.updateById(c);
            }
            SettlementListener l = listeners.get(orig.getBizType());
            if (l != null) l.onRefunded(cur, ref);
            events.publishEvent(new BillingEvents.SettlementRefunded(id, ref.getId(), reason));
        });
        return retryRefund(ref.getId());
    }

    /**
     * 按项目退费（退费申请批准后办理）。选中全部有效项目且之前没退过时按全额退费处理；否则部分退费：
     * <ul>
     *   <li>自费：退选中项目金额，折扣按金额比例分摊；</li>
     *   <li>医保：撤销原医保结算，按剩余项目重新上传明细并结算，统筹、个人账户、现金各退差额；</li>
     *   <li>患者自付部分原路退回：先退移动支付（部分退款），再退现金。</li>
     * </ul>
     * 原结算单改为"部分退费"（全部退完为"已退费"），生成一张负数退费单；发票在事务提交后红冲并按剩余项目重开。
     */
    public SettlementVO refundCharges(Long id, Collection<Long> chargeIds, String reason, Long requestId) {
        Settlement orig = settlements.selectById(id);
        if (orig == null || !Settlement.CHARGE.equals(orig.getKind())) throw BizException.notFound("settlement");
        String from = orig.getStatus();
        if (!Settlement.SETTLED.equals(from) && !Settlement.PARTIAL.equals(from)) throw new BizException("billing.notRefundable");
        List<Charge> live = charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getSettlementId, id)
                .eq(Charge::getStatus, Charge.PAID).orderByAsc(Charge::getId));
        Set<Long> sel = chargeIds == null ? Set.of() : new HashSet<>(chargeIds);
        List<Charge> picked = live.stream().filter(c -> sel.contains(c.getId())).toList();
        if (sel.isEmpty() || picked.size() != sel.size()) throw new BizException("billing.chargeNotRefundable");
        if (picked.size() == live.size() && Settlement.SETTLED.equals(from)) return refund(id, reason, requestId);

        if (settlements.transit(id, from, Settlement.REFUNDING) != 1) throw new BizException("billing.busy");
        List<Charge> remain = live.stream().filter(c -> !sel.contains(c.getId())).toList();
        BigDecimal refundTotal = sum(picked);
        BigDecimal liveTotal = sum(live);
        Effective eff = effective(orig);
        BigDecimal dFund = BigDecimal.ZERO, dAcct = BigDecimal.ZERO, dSelf, dDisc = BigDecimal.ZERO;
        String newSetlId = null, newBch = null;
        try {
            if (orig.getInsSetlId() != null) {
                ins.cancelSettle(orig.getInsPsnNo(), orig.getInsMdtrtId(), orig.getInsSetlId());
                try {
                    ins.cancelFees(orig.getInsMdtrtId(), orig.getInsPsnNo(), orig.getInsChrgBchno());
                } catch (ExtCallException e) {
                    log.warn("撤销医保明细失败 settleNo={}：{}", orig.getSettleNo(), e.getMessage());
                }
                if (remain.isEmpty()) {
                    dFund = eff.fund(); dAcct = eff.acct(); dSelf = eff.self();
                } else {
                    long n = settlements.selectCount(new LambdaQueryWrapper<Settlement>().eq(Settlement::getOrigSettlementId, id)) + 1;
                    newBch = "B" + orig.getSettleNo() + "-" + n;
                    uploadFees(orig, remain, newBch);
                    InsuranceClient.SettleResult r = ins.settle(new InsuranceClient.SettleRequest(orig.getInsPsnNo(), orig.getInsMdtrtId(), newBch,
                            orig.getInsCertType(), crypto.decrypt(orig.getInsCertNoEnc()), orig.getInsInsutype(), sum(remain),
                            eff.acct().signum() > 0));
                    newSetlId = r.setlId();
                    dFund = eff.fund().subtract(nz(r.fundPaySumamt()));
                    dAcct = eff.acct().subtract(nz(r.acctPay()));
                    dSelf = eff.self().subtract(nz(r.psnCashPay()));
                }
            } else {
                dDisc = remain.isEmpty() ? eff.discount()
                        : eff.discount().multiply(refundTotal).divide(liveTotal, 2, RoundingMode.HALF_UP);
                dSelf = refundTotal.subtract(dDisc);
            }
        } catch (RuntimeException e) {
            settlements.transit(id, Settlement.REFUNDING, from);
            throw e;
        }
        if (dSelf.signum() < 0) dSelf = BigDecimal.ZERO;     // 医保重算后个人负担增加的极端情况：不向患者追收
        SessionUser u = CurrentUser.getOrNull();
        Settlement ref = new Settlement();
        BigDecimal fFund = dFund, fAcct = dAcct, fSelf = dSelf, fDisc = dDisc;
        String fSetl = newSetlId, fBch = newBch;
        tx.executeWithoutResult(st -> {
            ref.setId(IdWorker.getId());
            ref.setSettleNo(seq.next("SETTLE_NO"));
            ref.setKind(Settlement.REFUND);
            ref.setOrigSettlementId(id);
            ref.setPatientId(orig.getPatientId());
            ref.setVisitId(orig.getVisitId());
            ref.setBizType(orig.getBizType());
            ref.setSettleType(orig.getSettleType());
            ref.setStatus(Settlement.PENDING);
            ref.setTotalAmount(fFund.add(fAcct).add(fSelf).add(fDisc).negate());
            ref.setFundPay(fFund.negate());
            ref.setAcctPay(fAcct.negate());
            ref.setSelfPay(fSelf.negate());
            ref.setDiscountAmount(fDisc.negate());
            ref.setInsPsnNo(orig.getInsPsnNo());
            ref.setInsInsutype(orig.getInsInsutype());
            ref.setInsMdtrtId(orig.getInsMdtrtId());
            ref.setInsSetlId(orig.getInsSetlId());
            ref.setRemark(truncate(reason, 200));
            ref.setRefundRequestId(requestId);
            if (u != null) { ref.setCashierId(u.userId()); ref.setCashierName(u.displayName()); }
            settlements.insert(ref);
            insertInsPayments(ref, BigDecimal.ONE);
            allocateSelfRefund(id, ref.getId(), fSelf);
            Settlement cur = settlements.selectById(id);
            cur.setStatus(remain.isEmpty() ? Settlement.REFUNDED : Settlement.PARTIAL);
            if (fSetl != null) { cur.setInsSetlId(fSetl); cur.setInsChrgBchno(fBch); }
            else if (cur.getInsSetlId() != null && remain.isEmpty()) cur.setInsSetlId(null);
            settlements.updateById(cur);
            for (Charge c : picked) {
                Charge x = charges.selectById(c.getId());
                x.setStatus(Charge.REFUNDED);
                x.setRefundSettlementId(ref.getId());
                if (charges.updateById(x) != 1) throw new BizException("error.concurrentUpdate");
            }
            if (remain.isEmpty()) {
                SettlementListener l = listeners.get(orig.getBizType());
                if (l != null) l.onRefunded(cur, ref);
            }
            events.publishEvent(new BillingEvents.SettlementRefunded(id, ref.getId(), reason));
        });
        return retryRefund(ref.getId());
    }

    /**
     * 预计原路退给患者的金额（与 {@link #refundCharges} 的算法一致）：自费结算按折扣比例扣除，
     * 退完剩余项目时退回全部剩余自付。医保结算的部分退费要重新结算才知道，返回 null。
     */
    public BigDecimal estimateSelfRefund(Long id, Collection<Long> chargeIds) {
        Settlement orig = settlements.selectById(id);
        if (orig == null || chargeIds == null || chargeIds.isEmpty()) return null;
        if (!Settlement.SETTLED.equals(orig.getStatus()) && !Settlement.PARTIAL.equals(orig.getStatus())) return null;
        List<Charge> live = charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getSettlementId, id).eq(Charge::getStatus, Charge.PAID));
        Set<Long> sel = new HashSet<>(chargeIds);
        List<Charge> picked = live.stream().filter(c -> sel.contains(c.getId())).toList();
        if (picked.size() != sel.size()) return null;
        boolean all = picked.size() == live.size();
        if (all && Settlement.SETTLED.equals(orig.getStatus())) return orig.getSelfPay().max(BigDecimal.ZERO);
        Effective eff = effective(orig);
        BigDecimal refundTotal = sum(picked);
        BigDecimal self;
        if (orig.getInsSetlId() != null) {
            if (!all) return null;
            self = eff.self();
        } else {
            self = refundTotal.subtract(all ? eff.discount() : eff.discount().multiply(refundTotal).divide(sum(live), 2, RoundingMode.HALF_UP));
        }
        return self.max(BigDecimal.ZERO);
    }

    /** 原结算单当前有效金额：原单 + 已有退费单（负数）。 */
    private record Effective(BigDecimal fund, BigDecimal acct, BigDecimal self, BigDecimal discount) {}

    private Effective effective(Settlement orig) {
        BigDecimal f = orig.getFundPay(), a = orig.getAcctPay(), s = orig.getSelfPay(), d = orig.getDiscountAmount();
        for (Settlement r : settlements.selectList(new LambdaQueryWrapper<Settlement>().eq(Settlement::getOrigSettlementId, orig.getId())
                .eq(Settlement::getKind, Settlement.REFUND))) {
            f = f.add(r.getFundPay()); a = a.add(r.getAcctPay()); s = s.add(r.getSelfPay()); d = d.add(r.getDiscountAmount());
        }
        return new Effective(f, a, s, d);
    }

    /** 自付部分原路退回：先退移动支付（可部分退款），再退现金；每笔原支付可退金额 = 原金额 - 已退金额。 */
    private void allocateSelfRefund(Long origId, Long refundId, BigDecimal amount) {
        BigDecimal left = amount;
        List<Payment> paid = new ArrayList<>(payments.selectList(new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, origId)
                .eq(Payment::getStatus, Payment.SUCCESS).in(Payment::getMethod, Payment.CASH, Payment.MOBILE).gt(Payment::getAmount, 0)));
        paid.sort(Comparator.comparing((Payment p) -> Payment.MOBILE.equals(p.getMethod()) ? 0 : 1).thenComparing(Payment::getCreatedAt));
        for (Payment p : paid) {
            if (left.signum() <= 0) break;
            List<Payment> done = payments.selectList(new LambdaQueryWrapper<Payment>().likeRight(Payment::getOutRefundNo, "R" + p.getId())
                    .ne(Payment::getStatus, Payment.CLOSED));
            BigDecimal refundable = p.getAmount().add(done.stream().filter(x -> x.getOutRefundNo().equals("R" + p.getId())
                    || x.getOutRefundNo().startsWith("R" + p.getId() + "-")).map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
            if (refundable.signum() <= 0) continue;
            BigDecimal take = left.min(refundable);
            Payment r = newPayment(refundId, p.getMethod(), take.negate());
            r.setOutRefundNo("R" + p.getId() + "-" + (done.size() + 1));
            if (Payment.MOBILE.equals(p.getMethod())) {
                r.setStatus(Payment.PENDING);
                r.setErrorMsg(p.getOutTradeNo());
            } else {
                r.setStatus(Payment.SUCCESS);
                r.setPaidAt(LocalDateTime.now());
            }
            payments.insert(r);
            left = left.subtract(take);
        }
        if (left.signum() > 0) throw new BizException("billing.refundExceedsPaid", left);
    }

    private static BigDecimal sum(List<Charge> rows) {
        return rows.stream().map(Charge::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** 执行（或重试）退费单中未完成的移动支付退款；全部完成后退费单置已完成。 */
    public SettlementVO retryRefund(Long refundId) {
        Settlement ref = settlements.selectById(refundId);
        if (ref == null || !Settlement.REFUND.equals(ref.getKind())) throw BizException.notFound("settlement");
        for (Payment r : payments.selectList(new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, refundId)
                .eq(Payment::getMethod, Payment.MOBILE).ne(Payment::getStatus, Payment.SUCCESS))) {
            retryMobileRefund(r);
        }
        boolean done = !payments.exists(new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, refundId)
                .ne(Payment::getStatus, Payment.SUCCESS));
        if (done && Settlement.PENDING.equals(ref.getStatus())) {
            tx.executeWithoutResult(st -> {
                ref.setStatus(Settlement.SETTLED);
                ref.setSettledAt(LocalDateTime.now());
                settlements.updateById(ref);
                seals.seal(com.his.integrity.SealService.SETTLEMENT, refundId);
            });
            audit.record("REFUND_COMPLETE", "BILLING", "SETTLEMENT", String.valueOf(refundId),
                    ref.getSettleNo() + " " + ref.getTotalAmount(), true, null);
        }
        return view(refundId);
    }

    private void retryMobileRefund(Payment r) {
        mobileRefund(r, payments.selectById(Long.valueOf(r.getOutRefundNo().substring(1).split("-")[0])));
    }

    void mobileRefund(Payment r, Payment orig) {
        try {
            PaymentGateway.RefundResult res = gateway.refund(orig.getOutTradeNo(), r.getOutRefundNo(), r.getAmount().negate(), orig.getAmount(), "退费");
            Payment cur = payments.selectById(r.getId());
            cur.setStatus("SUCCESS".equals(res.state()) ? Payment.SUCCESS : Payment.PENDING);
            cur.setTradeNo(res.refundId());
            cur.setChannel(orig.getChannel());
            cur.setPaidAt(res.refundedAt() == null ? LocalDateTime.now() : res.refundedAt());
            cur.setErrorMsg(Payment.SUCCESS.equals(cur.getStatus()) ? null : orig.getOutTradeNo());
            payments.updateById(cur);
        } catch (ExtCallException e) {
            log.warn("移动支付退款失败 outRefundNo={}：{}", r.getOutRefundNo(), e.getMessage());
            Payment cur = payments.selectById(r.getId());
            cur.setStatus(Payment.FAILED);
            cur.setErrorMsg(truncate(e.getMessage(), 200));
            payments.updateById(cur);
        }
    }

    // ------------------------------------------------------------------ 超时与工具

    /** 取消超时未付款的待缴费单（定时任务调用）。 */
    public int cancelExpired() {
        int minutes = params.getInt("bil.payExpireMinutes", 5);
        List<Settlement> list = settlements.selectList(new LambdaQueryWrapper<Settlement>()
                .eq(Settlement::getStatus, Settlement.PENDING).eq(Settlement::getKind, Settlement.CHARGE)
                .ne(Settlement::getBizType, BIZ_INPATIENT)     // 出院结算由住院处手工作废
                .lt(Settlement::getCreatedAt, LocalDateTime.now().minusMinutes(minutes)).last("LIMIT 100"));
        int n = 0;
        for (Settlement s : list) {
            try {
                // 还有未过期的移动支付订单（刚刚重新下单）则等它过期
                if (pendingMobile(s.getId()).stream().anyMatch(p -> p.getExpireAt() != null && p.getExpireAt().isAfter(LocalDateTime.now()))) continue;
                refresh(s.getId());
                if (Settlement.PENDING.equals(settlements.selectById(s.getId()).getStatus())) {
                    cancel(s.getId(), null);
                    n++;
                }
            } catch (RuntimeException e) {
                log.warn("取消超时单据失败 settleNo={}：{}", s.getSettleNo(), e.getMessage());
            }
        }
        return n;
    }

    /** 重试未完成的移动支付退款（定时任务调用），包括已取消单据的原路退回。 */
    public void retryPendingRefunds() {
        for (Payment r : payments.selectList(new LambdaQueryWrapper<Payment>().eq(Payment::getMethod, Payment.MOBILE)
                .isNotNull(Payment::getOutRefundNo).in(Payment::getStatus, Payment.PENDING, Payment.FAILED).last("LIMIT 50"))) {
            try { retryMobileRefund(r); } catch (RuntimeException e) { log.warn("重试退款失败 outRefundNo={}：{}", r.getOutRefundNo(), e.getMessage()); }
        }
        for (Settlement s : settlements.selectList(new LambdaQueryWrapper<Settlement>().eq(Settlement::getKind, Settlement.REFUND)
                .eq(Settlement::getStatus, Settlement.PENDING).last("LIMIT 50"))) {
            try { retryRefund(s.getId()); } catch (RuntimeException e) { log.warn("重试退款失败 settleNo={}：{}", s.getSettleNo(), e.getMessage()); }
        }
    }

    private void closePendingMobile(Long id) {
        for (Payment p : pendingMobile(id)) {
            try {
                PaymentGateway.PayOrder o = gateway.query(p.getOutTradeNo());
                if ("SUCCESS".equals(o.state()) || "REFUND".equals(o.state())) {
                    applyOrder(p.getId(), o);
                    continue;
                }
                if (!"CLOSED".equals(o.state()) && !"PAYERROR".equals(o.state())) gateway.close(p.getOutTradeNo());
                markPayment(p.getId(), Payment.CLOSED, null, null);
            } catch (ExtCallException e) {
                // 订单不存在（下单超时未到达平台）可直接作废；其他错误不能确认未付款，不能改收其他方式
                if ("ORDERNOTEXIST".equals(e.getErrCode())) { markPayment(p.getId(), Payment.CLOSED, null, null); continue; }
                throw new BizException("billing.mobilePending");
            }
        }
    }

    private List<Payment> pendingMobile(Long settlementId) {
        return payments.selectList(new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, settlementId)
                .eq(Payment::getMethod, Payment.MOBILE).eq(Payment::getStatus, Payment.PENDING).isNotNull(Payment::getOutTradeNo));
    }

    private void markPayment(Long id, String status, String tradeNo, String err) {
        Payment p = payments.selectById(id);
        if (Payment.SUCCESS.equals(p.getStatus())) return;
        p.setStatus(status);
        if (tradeNo != null) p.setTradeNo(tradeNo);
        p.setErrorMsg(err == null ? null : truncate(err, 200));
        payments.updateById(p);
    }

    /** 已收的自付金额（现金 + 移动支付 + 出院结算的押金冲抵，含退回的负数）。 */
    BigDecimal paidSelf(Long settlementId) {
        return payments.selectList(new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, settlementId)
                        .eq(Payment::getStatus, Payment.SUCCESS).in(Payment::getMethod, Payment.CASH, Payment.MOBILE, Payment.DEPOSIT))
                .stream().map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    Payment newPayment(Long settlementId, String method, BigDecimal amount) {
        Payment p = new Payment();
        p.setId(IdWorker.getId());
        p.setSettlementId(settlementId);
        p.setMethod(method);
        p.setAmount(amount);
        return p;
    }

    Settlement pending(Long id) {
        Settlement s = settlements.selectById(id);
        if (s == null || !Settlement.CHARGE.equals(s.getKind())) throw BizException.notFound("settlement");
        if (Settlement.SETTLING.equals(s.getStatus())) throw new BizException("billing.busy");
        if (!Settlement.PENDING.equals(s.getStatus())) throw new BizException("billing.notPending");
        return s;
    }

    SettlementListener listener(String bizType) { return listeners.get(bizType); }

    public Settlement get(Long id) {
        Settlement s = settlements.selectById(id);
        if (s == null) throw BizException.notFound("settlement");
        return s;
    }

    /** 某张收费单的退费单（最新一张）。 */
    public Settlement refundOf(Long origId) {
        return settlements.selectOne(new LambdaQueryWrapper<Settlement>().eq(Settlement::getOrigSettlementId, origId)
                .orderByDesc(Settlement::getCreatedAt).last("LIMIT 1"));
    }

    public SettlementVO view(Long id) {
        Settlement s = get(id);
        List<ChargeVO> cs = charges.selectList(new LambdaQueryWrapper<Charge>()
                        .eq(Settlement.REFUND.equals(s.getKind()) ? Charge::getRefundSettlementId : Charge::getSettlementId, id)
                        .orderByAsc(Charge::getId))
                .stream().map(c -> new ChargeVO(c.getId(), c.getItemType(), c.getItemCode(), c.getItemName(), c.getSpec(), c.getUnit(),
                        c.getQty(), c.getUnitPrice(), c.getAmount(), c.getFeeCategory(), c.getStatus(), c.getSourceType(), c.getSourceId(),
                        c.getRefundSettlementId())).toList();
        List<PaymentVO> ps = payments.selectList(new LambdaQueryWrapper<Payment>().eq(Payment::getSettlementId, id).orderByAsc(Payment::getCreatedAt))
                .stream().map(p -> new PaymentVO(p.getId(), p.getMethod(), p.getAmount(), p.getReceived(), p.getChangeAmount(), p.getPayMode(),
                        p.getOutTradeNo(), p.getChannel(), Payment.PENDING.equals(p.getStatus()) ? p.getCodeUrl() : null, p.getExpireAt(),
                        p.getStatus(), p.getPaidAt(), Payment.FAILED.equals(p.getStatus()) ? p.getErrorMsg() : null)).toList();
        return new SettlementVO(s.getId(), s.getSettleNo(), s.getKind(), s.getOrigSettlementId(), s.getPatientId(), s.getVisitId(),
                s.getBizType(), s.getSettleType(), s.getStatus(), s.getTotalAmount(), s.getFundPay(), s.getAcctPay(), s.getSelfPay(),
                s.getDiscountAmount(), paidSelf(id), s.getCashierName(), s.getSettledAt(), s.getInsSetlId() != null, s.getRemark(), cs, ps,
                s.getDiscountRate(), s.getDiscountAuthName(), s.getDiscountReason(), s.getDailyCloseId(), invoicesOf(s));
    }

    private List<InvoiceVO> invoicesOf(Settlement s) {
        Long sid = Settlement.REFUND.equals(s.getKind()) ? s.getOrigSettlementId() : s.getId();
        return invoices.selectList(new LambdaQueryWrapper<BillingEntities.Invoice>().eq(BillingEntities.Invoice::getSettlementId, sid)
                        .orderByAsc(BillingEntities.Invoice::getCreatedAt))
                .stream().map(i -> new InvoiceVO(i.getId(), i.getInvoiceType(), i.getInvoiceNo(), i.getStatus(), i.getTotalAmount(), i.getIssuedAt(),
                        i.getFileUrl(), i.getErrorMsg(), i.getRedReason())).toList();
    }

    private static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    static String truncate(String s, int n) { return s == null || s.length() <= n ? s : s.substring(0, n); }
}
