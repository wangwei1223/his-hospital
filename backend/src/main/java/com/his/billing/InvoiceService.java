package com.his.billing;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.his.billing.BillingEntities.Invoice;
import com.his.common.exception.BizException;
import com.his.common.seq.SeqService;
import com.his.ext.ExtCallException;
import com.his.ext.einvoice.EInvoiceClient;
import com.his.patient.PatientService;
import com.his.system.service.ParamService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 数电发票（OPD-14）：收费完成后自动开蓝票；退费时全额红冲，部分退费再按剩余项目开新蓝票。
 * <p>
 * 开票在收费事务提交之后调用发票平台；结果未知（超时）记为"开票中"，定时任务用同一请求流水号查询或重发（平台按流水号幂等）；
 * 失败记为"失败"，可手工或由定时任务重试。发票金额 = 有效项目金额 - 剩余折扣（折扣作为一行负数明细）。
 */
@Slf4j
@Service
public class InvoiceService {
    private static final int MAX_AUTO_RETRY = 5;

    private final BillingMappers.InvoiceMapper invoices;
    private final BillingMappers.SettlementMapper settlements;
    private final BillingMappers.ChargeMapper charges;
    private final EInvoiceClient client;
    private final SeqService seq;
    private final ParamService params;
    private final PatientService patients;
    private final TransactionTemplate txNew;
    private final org.springframework.beans.factory.ObjectProvider<InpatientSettleService> inpatient;

    public InvoiceService(BillingMappers.InvoiceMapper invoices, BillingMappers.SettlementMapper settlements, BillingMappers.ChargeMapper charges,
                          EInvoiceClient client, SeqService seq, ParamService params, PatientService patients, PlatformTransactionManager tm,
                          org.springframework.beans.factory.ObjectProvider<InpatientSettleService> inpatient) {
        this.inpatient = inpatient;
        this.invoices = invoices; this.settlements = settlements; this.charges = charges; this.client = client; this.seq = seq;
        this.params = params; this.patients = patients;
        this.txNew = new TransactionTemplate(tm);
        this.txNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ------------------------------------------------------------------ 事件

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCompleted(BillingEvents.SettlementCompleted e) {
        if (!params.getBool("bil.invoiceAuto", true)) return;
        Settlement s = settlements.selectById(e.settlementId());
        if (s == null || SettlementService.NO_INVOICE.contains(s.getBizType())) return;
        try { issue(e.settlementId()); } catch (RuntimeException ex) { log.warn("自动开票失败 settlementId={}：{}", e.settlementId(), ex.getMessage()); }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRefunded(BillingEvents.SettlementRefunded e) {
        try { afterRefund(e.settlementId(), e.reason()); } catch (RuntimeException ex) { log.warn("退费后发票处理失败 settlementId={}：{}", e.settlementId(), ex.getMessage()); }
    }

    // ------------------------------------------------------------------ 开票

    /** 为收费结算单开蓝票（已有开票中 / 已开具的蓝票则直接返回；失败的重试）。没有可开金额返回 null。 */
    public Invoice issue(Long settlementId) {
        Settlement s = settlements.selectById(settlementId);
        if (s == null || !Settlement.CHARGE.equals(s.getKind())) throw BizException.notFound("settlement");
        if (SettlementService.NO_INVOICE.contains(s.getBizType())) throw new BizException("billing.invoiceNotAllowed");
        if (!Set.of(Settlement.SETTLED, Settlement.PARTIAL).contains(s.getStatus())) throw new BizException("billing.invoiceNotAllowed");
        Invoice live = liveBlue(settlementId);
        if (live != null) return Invoice.FAILED.equals(live.getStatus()) ? retry(live.getId()) : live;
        // 上一张蓝票的红冲还没完成：等红冲完成后再开
        if (invoices.exists(new LambdaQueryWrapper<Invoice>().eq(Invoice::getSettlementId, settlementId).eq(Invoice::getInvoiceType, Invoice.RED)
                .in(Invoice::getStatus, Invoice.PENDING, Invoice.FAILED))) return null;
        Lines l = lines(s);
        if (l.total().signum() <= 0) return null;
        Invoice inv = new Invoice();
        inv.setId(IdWorker.getId());
        inv.setSettlementId(settlementId);
        inv.setPatientId(s.getPatientId());
        inv.setInvoiceType(Invoice.BLUE);
        inv.setRequestNo(seq.next("INVOICE_REQ_NO"));
        inv.setStatus(Invoice.PENDING);
        inv.setTotalAmount(l.total());
        inv.setBuyerType("PERSON");
        inv.setBuyerName(patients.get(s.getPatientId()).getName());
        inv.setRetryCount(0);
        txNew.executeWithoutResult(st -> invoices.insert(inv));
        return callIssue(inv, s, l);
    }

    private record Lines(List<EInvoiceClient.Item> items, BigDecimal total) {}

    /** 有效（已缴未退）项目 + 剩余折扣。 */
    private Lines lines(Settlement s) {
        List<EInvoiceClient.Item> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        // 住院发票按收费类别开（床位费、西药费、化验费……）
        if (SettlementService.BIZ_INPATIENT.equals(s.getBizType())) {
            for (InpatientSettleService.CategoryRow r : inpatient.getObject().categories(charges.selectList(new LambdaQueryWrapper<Charge>()
                    .eq(Charge::getSettlementId, s.getId()).eq(Charge::getStatus, Charge.PAID)))) {
                items.add(new EInvoiceClient.Item(r.name(), null, null, BigDecimal.ONE, r.amount(), r.amount(), BigDecimal.ZERO));
                total = total.add(r.amount());
            }
            return new Lines(items, total);
        }
        for (Charge c : charges.selectList(new LambdaQueryWrapper<Charge>().eq(Charge::getSettlementId, s.getId())
                .eq(Charge::getStatus, Charge.PAID).orderByAsc(Charge::getId))) {
            items.add(new EInvoiceClient.Item(c.getItemName(), c.getSpec(), c.getUnit(), c.getQty(), c.getUnitPrice(), c.getAmount(), BigDecimal.ZERO));
            total = total.add(c.getAmount());
        }
        BigDecimal discount = s.getDiscountAmount();
        for (Settlement r : settlements.selectList(new LambdaQueryWrapper<Settlement>().eq(Settlement::getOrigSettlementId, s.getId())
                .eq(Settlement::getKind, Settlement.REFUND))) discount = discount.add(r.getDiscountAmount());
        if (discount.signum() > 0 && !items.isEmpty()) {
            items.add(new EInvoiceClient.Item("优惠", null, null, BigDecimal.ONE, discount.negate(), discount.negate(), BigDecimal.ZERO));
            total = total.subtract(discount);
        }
        return new Lines(items, total);
    }

    private Invoice callIssue(Invoice inv, Settlement s, Lines l) {
        try {
            EInvoiceClient.Invoice r = client.issue(new EInvoiceClient.IssueRequest(inv.getRequestNo(), "PERSON", inv.getBuyerName(), null,
                    inv.getTotalAmount(), l.items(), (SettlementService.BIZ_INPATIENT.equals(s.getBizType()) ? "住院结算 " : "门诊收费 ") + s.getSettleNo(),
                    s.getCashierName()));
            return markIssued(inv.getId(), r);
        } catch (ExtCallException e) {
            return markError(inv.getId(), e);
        }
    }

    private Invoice markIssued(Long id, EInvoiceClient.Invoice r) {
        return txNew.execute(st -> {
            Invoice cur = invoices.selectById(id);
            cur.setInvoiceNo(r.invoiceNo());
            cur.setStatus(Invoice.ISSUED);
            cur.setTaxAmount(r.taxAmount());
            cur.setIssuedAt(r.issuedAt() == null ? LocalDateTime.now() : r.issuedAt());
            cur.setFileUrl(r.fileUrl());
            cur.setErrorMsg(null);
            invoices.updateById(cur);
            return cur;
        });
    }

    private Invoice markError(Long id, ExtCallException e) {
        log.warn("发票平台调用失败 invoiceId={}：{}", id, e.getMessage());
        return txNew.execute(st -> {
            Invoice cur = invoices.selectById(id);
            cur.setStatus(e.isUncertain() ? Invoice.PENDING : Invoice.FAILED);
            cur.setErrorMsg(truncate(e.getMessage(), 300));
            cur.setRetryCount(cur.getRetryCount() + 1);
            invoices.updateById(cur);
            return cur;
        });
    }

    /** 重试开票 / 红冲（同一请求流水号，平台幂等）。开票中的先查询。 */
    public Invoice retry(Long invoiceId) {
        Invoice inv = invoices.selectById(invoiceId);
        if (inv == null) throw BizException.notFound("invoice");
        if (!Set.of(Invoice.PENDING, Invoice.FAILED).contains(inv.getStatus())) return inv;
        Settlement s = settlements.selectById(inv.getSettlementId());
        try {
            EInvoiceClient.Invoice found = client.query(inv.getRequestNo());
            if (found != null) {
                Invoice done = markIssued(inv.getId(), found);
                if (Invoice.RED.equals(inv.getInvoiceType())) afterRed(done);
                return done;
            }
        } catch (ExtCallException e) {
            return markError(inv.getId(), e);
        }
        if (Invoice.RED.equals(inv.getInvoiceType())) return callRed(inv);
        Lines l = lines(s);
        // 开票失败期间又发生了退费：金额已变，作废这张，按现在的项目重开
        if (l.total().compareTo(inv.getTotalAmount()) != 0) {
            markVoid(inv.getId());
            return l.total().signum() > 0 ? issue(s.getId()) : null;
        }
        return callIssue(inv, s, l);
    }

    // ------------------------------------------------------------------ 退费后：红冲、重开

    /** 退费后：红冲现有蓝票（未开出的作废）；仍有有效项目时按剩余项目开新蓝票。 */
    public void afterRefund(Long settlementId, String reason) {
        Invoice blue = liveBlue(settlementId);
        if (blue != null && !Invoice.ISSUED.equals(blue.getStatus())) {
            // 开票中 / 失败：先查平台是否其实已开出
            EInvoiceClient.Invoice found = client.query(blue.getRequestNo());
            if (found != null) blue = markIssued(blue.getId(), found);
            else { markVoid(blue.getId()); blue = null; }
        }
        if (blue != null) {
            Invoice red = new Invoice();
            red.setId(IdWorker.getId());
            red.setSettlementId(settlementId);
            red.setPatientId(blue.getPatientId());
            red.setInvoiceType(Invoice.RED);
            red.setRequestNo(seq.next("INVOICE_REQ_NO"));
            red.setOrigInvoiceId(blue.getId());
            red.setStatus(Invoice.PENDING);
            red.setTotalAmount(blue.getTotalAmount().negate());
            red.setBuyerType(blue.getBuyerType());
            red.setBuyerName(blue.getBuyerName());
            red.setRetryCount(0);
            red.setRedReason(truncate(reason == null || reason.isBlank() ? "退费" : reason, 200));
            txNew.executeWithoutResult(st -> invoices.insert(red));
            Invoice r = callRed(red);
            if (!Invoice.ISSUED.equals(r.getStatus())) return;     // 红冲未完成：由定时任务重试，完成后再开新票
        } else if (params.getBool("bil.invoiceAuto", true)) {
            reissueIfPartial(settlementId);
        }
    }

    private Invoice callRed(Invoice red) {
        Invoice blue = invoices.selectById(red.getOrigInvoiceId());
        try {
            EInvoiceClient.Invoice r = client.red(blue.getInvoiceNo(), red.getRequestNo(), red.getRedReason());
            Invoice done = markIssued(red.getId(), r);
            afterRed(done);
            return done;
        } catch (ExtCallException e) {
            return markError(red.getId(), e);
        }
    }

    /** 红票开出：蓝票置已红冲，部分退费的再开新蓝票。 */
    private void afterRed(Invoice red) {
        txNew.executeWithoutResult(st -> {
            Invoice blue = invoices.selectById(red.getOrigInvoiceId());
            blue.setStatus(Invoice.REDDED);
            blue.setRedReason(red.getRedReason());
            invoices.updateById(blue);
        });
        reissueIfPartial(red.getSettlementId());
    }

    private void reissueIfPartial(Long settlementId) {
        Settlement s = settlements.selectById(settlementId);
        if (Settlement.PARTIAL.equals(s.getStatus())) issue(settlementId);
    }

    private void markVoid(Long id) {
        txNew.executeWithoutResult(st -> {
            Invoice cur = invoices.selectById(id);
            cur.setStatus(Invoice.VOID);
            invoices.updateById(cur);
        });
    }

    /** 有效蓝票：开票中 / 已开具 / 失败（待重试）。 */
    private Invoice liveBlue(Long settlementId) {
        return invoices.selectOne(new LambdaQueryWrapper<Invoice>().eq(Invoice::getSettlementId, settlementId)
                .eq(Invoice::getInvoiceType, Invoice.BLUE).in(Invoice::getStatus, Invoice.PENDING, Invoice.ISSUED, Invoice.FAILED)
                .orderByDesc(Invoice::getCreatedAt).last("LIMIT 1"));
    }

    // ------------------------------------------------------------------ 定时重试

    /** 开票中超过 1 分钟的查询确认；失败的自动重试有限次数（之后需手工重试）。 */
    public void retryPending() {
        for (Invoice inv : invoices.selectList(new LambdaQueryWrapper<Invoice>()
                .and(w -> w.eq(Invoice::getStatus, Invoice.PENDING).lt(Invoice::getUpdatedAt, LocalDateTime.now().minusMinutes(1))
                        .or().eq(Invoice::getStatus, Invoice.FAILED).lt(Invoice::getRetryCount, MAX_AUTO_RETRY))
                .orderByAsc(Invoice::getCreatedAt).last("LIMIT 50"))) {
            try { retry(inv.getId()); } catch (RuntimeException e) { log.warn("重试开票失败 invoiceId={}：{}", inv.getId(), e.getMessage()); }
        }
    }

    private static String truncate(String s, int n) { return s == null || s.length() <= n ? s : s.substring(0, n); }
}
