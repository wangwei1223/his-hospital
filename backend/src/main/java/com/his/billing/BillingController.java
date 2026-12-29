package com.his.billing;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.common.exception.BizException;
import com.his.billing.SettlementService.*;
import com.his.security.CurrentUser;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** 结算单：查看、收费、折扣、取消（门诊收费单）、查询支付结果、重试退款、发票。挂号的取消与退费走挂号接口（要校验挂号业务规则）。 */
@RestController
@RequestMapping("/api/billing/settlements")
public class BillingController {
    private static final String COLLECT = "hasAnyAuthority('opd:register','opd:charge','opd:clinic:settle')";
    private final SettlementService service;
    private final SettlementQueryService query;
    private final OutpatientChargeService outpatient;
    private final InvoiceService invoices;
    private final RefundService refunds;

    public BillingController(SettlementService service, SettlementQueryService query, OutpatientChargeService outpatient,
                             InvoiceService invoices, RefundService refunds) {
        this.service = service; this.query = query; this.outpatient = outpatient; this.invoices = invoices; this.refunds = refunds;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('billing:settlement')")
    public ApiResult<PageResult<SettlementQueryService.Row>> page(PageQuery q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String keyword, @RequestParam(required = false) String bizType,
            @RequestParam(required = false) String kind, @RequestParam(required = false) String status,
            @RequestParam(required = false) Long patientId) {
        return ApiResult.ok(query.page(q, from, to, keyword, bizType, kind, status, patientId, CurrentUser.get().has("billing:settlement:all")));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('opd:register','opd:charge','opd:clinic:settle','billing:settlement')")
    public ApiResult<SettlementVO> get(@PathVariable Long id) { return ApiResult.ok(service.view(id)); }

    /** 费用清单等打印用的患者抬头：有收费记录权限即可，不需要患者档案权限（DEF-017）。 */
    @GetMapping("/{id}/print-patient")
    @PreAuthorize("hasAnyAuthority('opd:register','opd:charge','opd:clinic:settle','billing:settlement')")
    public ApiResult<SettlementQueryService.PrintPatient> printPatient(@PathVariable Long id) { return ApiResult.ok(query.printPatient(id)); }

    @PostMapping("/{id}/pay")
    @PreAuthorize(COLLECT)
    @Audited(action = "PAY", module = "BILLING", targetType = "SETTLEMENT")
    public ApiResult<SettlementVO> pay(@PathVariable Long id, @RequestBody PayForm f) { return ApiResult.ok(service.pay(id, f)); }

    @PostMapping("/{id}/presettle")
    @PreAuthorize(COLLECT)
    public ApiResult<SettlementVO> preSettle(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean acctUsed) {
        return ApiResult.ok(service.preSettle(id, acctUsed));
    }

    /** 查询移动支付结果（扫码、付款码输密码时轮询）。 */
    @PostMapping("/{id}/refresh")
    @PreAuthorize(COLLECT)
    public ApiResult<SettlementVO> refresh(@PathVariable Long id) { return ApiResult.ok(service.refresh(id)); }

    /** 取消门诊收费的待缴费单（明细回到未缴费）。挂号单走退号 / 取消挂号接口。 */
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAnyAuthority('opd:charge','opd:clinic:settle')")
    @Audited(action = "CANCEL_BILL", module = "BILLING", targetType = "SETTLEMENT")
    public ApiResult<SettlementVO> cancel(@PathVariable Long id) {
        if (!OutpatientChargeService.BIZ_TYPE.equals(service.get(id).getBizType())) throw new BizException("billing.notOutpatientBill");
        return ApiResult.ok(service.cancel(id, null));
    }

    @PostMapping("/{id}/discount")
    @PreAuthorize("hasAuthority('billing:discount')")
    @Audited(action = "DISCOUNT", module = "BILLING", targetType = "SETTLEMENT")
    public ApiResult<SettlementVO> discount(@PathVariable Long id, @RequestBody OutpatientChargeService.DiscountForm f) {
        return ApiResult.ok(outpatient.discount(id, f));
    }

    @PostMapping("/{id}/retry-refund")
    @PreAuthorize("hasAnyAuthority('opd:register','billing:refund:apply')")
    @Audited(action = "RETRY_REFUND", module = "BILLING", targetType = "SETTLEMENT")
    public ApiResult<SettlementVO> retryRefund(@PathVariable Long id) { return ApiResult.ok(service.retryRefund(id)); }

    /** 手工开票（自动开票关闭或之前没开出时）。 */
    @PostMapping("/{id}/invoice")
    @PreAuthorize("hasAnyAuthority('opd:register','opd:charge','billing:refund:apply')")
    @Audited(action = "ISSUE_INVOICE", module = "BILLING", targetType = "SETTLEMENT")
    public ApiResult<SettlementVO> issueInvoice(@PathVariable Long id) {
        invoices.issue(id);
        return ApiResult.ok(service.view(id));
    }

    @PostMapping("/invoices/{invoiceId}/retry")
    @PreAuthorize("hasAnyAuthority('opd:register','opd:charge','billing:refund:apply')")
    @Audited(action = "RETRY_INVOICE", module = "BILLING", targetType = "INVOICE")
    public ApiResult<Void> retryInvoice(@PathVariable Long invoiceId) {
        invoices.retry(invoiceId);
        return ApiResult.ok(null);
    }

    @GetMapping("/{id}/refund-requests")
    @PreAuthorize("hasAnyAuthority('billing:settlement','billing:refund')")
    public ApiResult<List<RefundService.RequestVO>> refundRequests(@PathVariable Long id) { return ApiResult.ok(refunds.ofSettlement(id)); }
}
