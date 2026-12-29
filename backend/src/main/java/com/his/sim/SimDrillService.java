package com.his.sim;

import com.his.catalog.CodeMap;
import com.his.catalog.CodeMapService;
import com.his.catalog.PriceService;
import com.his.common.exception.BizException;
import com.his.common.i18n.Messages;
import com.his.ext.einvoice.EInvoiceClient;
import com.his.ext.insurance.InsuranceClient;
import com.his.ext.PayloadMasker;
import com.his.ext.payment.PaymentGateway;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * 接口联调演练：通过院内的正式客户端（与将来接真实接口时同一套代码）调用模拟服务，
 * 逐步返回每一步的结果和错误，用于验证报文、演示流程和培训。
 */
@Service
public class SimDrillService {
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final Map<String, String> NHSA_SYSTEM = Map.of("CHARGE", "NHSA-SERVICE", "DRUG", "NHSA-DRUG", "MATERIAL", "NHSA-MATERIAL");

    private final InsuranceClient ins;
    private final PaymentGateway pay;
    private final EInvoiceClient einv;
    private final PriceService prices;
    private final CodeMapService codeMaps;
    private final Messages messages;
    private final JsonMapper json;

    public SimDrillService(InsuranceClient ins, PaymentGateway pay, EInvoiceClient einv, PriceService prices,
                           CodeMapService codeMaps, Messages messages, JsonMapper json) {
        this.ins = ins; this.pay = pay; this.einv = einv; this.prices = prices; this.codeMaps = codeMaps; this.messages = messages;
        this.json = json;
    }

    /** 演练的一步：接口编号、是否成功、耗时、错误信息、结果（展示用，已按接口日志规则脱敏）。 */
    public record Step(String code, boolean ok, long ms, String error, Object result) {}

    private static String stamp() { return LocalDateTime.now().format(TS) + ThreadLocalRandom.current().nextInt(100, 1000); }

    /** 执行一步；失败时记录错误并返回 null，调用方据此中止后续步骤。 */
    private <T> T step(List<Step> steps, String code, Supplier<T> s) {
        long t0 = System.nanoTime();
        try {
            T r = s.get();
            // 后续步骤使用原始结果 r；返回给页面的是脱敏副本
            steps.add(new Step(code, true, (System.nanoTime() - t0) / 1_000_000, null, PayloadMasker.maskTree(json, r)));
            return r;
        } catch (BizException e) {
            steps.add(new Step(code, false, (System.nanoTime() - t0) / 1_000_000, messages.get(e.getMessageKey(), e.getArgs()), null));
            return null;
        }
    }

    // ------------------------------------------------------------------ 医保

    public record PersonQueryForm(String certType, String certNo, String psnName) {}

    public List<Step> insQuery(PersonQueryForm f) {
        List<Step> steps = new ArrayList<>();
        step(steps, "1101", () -> ins.queryPerson(query(f), "DRILL"));
        return steps;
    }

    private static InsuranceClient.PersonQuery query(PersonQueryForm f) {
        String type = f.certType() == null ? "02" : f.certType();
        if (!Set.of("01", "02", "03").contains(type) || f.certNo() == null || f.certNo().isBlank()) throw new BizException("error.validation", "certNo");
        String no = f.certNo().trim();
        return new InsuranceClient.PersonQuery(type, no, "03".equals(type) ? no : null, f.psnName());
    }

    /** @param type CHARGE / DRUG / MATERIAL，code 院内码 */
    public record DrillItem(String type, String code, BigDecimal qty) {}
    public record OtpDrillForm(String certType, String certNo, List<DrillItem> items, Boolean acctUsed, Boolean preSettleOnly) {}

    /** 门诊医保结算全流程：1101 → 2201 → 2204 → 2206 → 2207。 */
    public List<Step> insOutpatient(OtpDrillForm f) {
        if (f.items() == null || f.items().isEmpty() || f.items().size() > 50) throw new BizException("error.validation", "items");
        // 先在院内取价与对照，院内数据有问题时不去调医保
        List<InsuranceClient.FeeDetail> details = new ArrayList<>();
        int sn = 1;
        for (DrillItem i : f.items()) {
            if (!NHSA_SYSTEM.containsKey(i.type()) || i.qty() == null || i.qty().signum() <= 0) throw new BizException("error.validation", "items");
            PriceService.Quote q = prices.quote(i.type(), i.code(), i.qty(), null);
            CodeMap m = codeMaps.defaults(i.type(), List.of(i.code()), List.of(NHSA_SYSTEM.get(i.type()))).get(i.code());
            details.add(new InsuranceClient.FeeDetail(String.format("%04d", sn++), m == null ? null : m.getExternalCode(), i.code(),
                    i.qty(), q.unitPrice(), q.amount(), null, null, LocalDateTime.now()));
        }
        List<Step> steps = new ArrayList<>();
        InsuranceClient.PersonInfo p = step(steps, "1101", () -> ins.queryPerson(query(new PersonQueryForm(f.certType(), f.certNo(), null)), "DRILL"));
        if (p == null) return steps;
        String insutype = p.insuinfo().isEmpty() ? "310" : p.insuinfo().getFirst().insutype();
        String certType = f.certType() == null ? "02" : f.certType();
        String otpNo = "DR" + stamp();
        InsuranceClient.RegisterResult reg = step(steps, "2201", () -> ins.register(new InsuranceClient.OtpRegister(p.psnNo(), insutype,
                certType, f.certNo().trim(), otpNo, null, null, null, null, LocalDateTime.now())));
        if (reg == null) return steps;
        String bch = "B" + stamp();
        List<InsuranceClient.FeeResult> fees = step(steps, "2204", () -> ins.uploadFees(reg.mdtrtId(), p.psnNo(), bch, details));
        if (fees == null) return steps;
        BigDecimal total = details.stream().map(InsuranceClient.FeeDetail::detItemFeeSumamt).reduce(BigDecimal.ZERO, BigDecimal::add);
        var req = new InsuranceClient.SettleRequest(p.psnNo(), reg.mdtrtId(), bch, certType, f.certNo().trim(), insutype, total, Boolean.TRUE.equals(f.acctUsed()));
        if (step(steps, "2206", () -> ins.preSettle(req)) == null || Boolean.TRUE.equals(f.preSettleOnly())) return steps;
        step(steps, "2207", () -> ins.settle(req));
        return steps;
    }

    public record CancelSettleForm(String psnNo, String mdtrtId, String setlId) {}

    public List<Step> insCancel(CancelSettleForm f) {
        List<Step> steps = new ArrayList<>();
        step(steps, "2208", () -> ins.cancelSettle(f.psnNo(), f.mdtrtId(), f.setlId()));
        return steps;
    }

    public List<Step> insQuerySettle(CancelSettleForm f) {
        List<Step> steps = new ArrayList<>();
        step(steps, "5203", () -> Optional.ofNullable(ins.querySettlement(f.psnNo(), f.mdtrtId(), f.setlId())));
        return steps;
    }

    public record ReconForm(String insutype, LocalDate begndate, LocalDate enddate, BigDecimal medfeeSumamt, BigDecimal fundPaySumamt,
                            BigDecimal acctPay, Integer count) {}

    public List<Step> insRecon(ReconForm f) {
        if (f.begndate() == null || f.enddate() == null || f.enddate().isBefore(f.begndate())) throw new BizException("error.validation", "date");
        List<Step> steps = new ArrayList<>();
        step(steps, "3201", () -> ins.reconcileTotal(new InsuranceClient.ReconRequest(f.insutype(), "11", f.begndate(), f.enddate(),
                nz(f.medfeeSumamt()), nz(f.fundPaySumamt()), nz(f.acctPay()), f.count() == null ? 0 : f.count())));
        return steps;
    }

    private static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    // ------------------------------------------------------------------ 支付

    /** @param mode NATIVE 扫码 / MICROPAY 付款码 */
    public record PayForm(String mode, BigDecimal amount, String authCode) {}

    public List<Step> payCreate(PayForm f) {
        if (f.amount() == null || f.amount().signum() <= 0 || f.amount().scale() > 2) throw new BizException("error.validation", "amount");
        String no = "T" + stamp();
        List<Step> steps = new ArrayList<>();
        if ("MICROPAY".equals(f.mode())) step(steps, "pay.micropay", () -> pay.micropay(no, f.amount(), "联调测试", f.authCode()));
        else step(steps, "pay.native", () -> pay.nativePay(no, f.amount(), "联调测试", 30));
        return steps;
    }

    public List<Step> payQuery(String outTradeNo) {
        List<Step> steps = new ArrayList<>();
        step(steps, "pay.query", () -> pay.query(outTradeNo));
        return steps;
    }

    public List<Step> payClose(String outTradeNo) {
        List<Step> steps = new ArrayList<>();
        step(steps, "pay.close", () -> { pay.close(outTradeNo); return Map.of("outTradeNo", outTradeNo); });
        return steps;
    }

    public record RefundForm(String outTradeNo, BigDecimal amount) {}

    public List<Step> payRefund(RefundForm f) {
        if (f.amount() == null || f.amount().signum() <= 0 || f.amount().scale() > 2) throw new BizException("error.validation", "amount");
        List<Step> steps = new ArrayList<>();
        PaymentGateway.PayOrder o = step(steps, "pay.query", () -> pay.query(f.outTradeNo()));
        if (o == null) return steps;
        step(steps, "pay.refund", () -> pay.refund(f.outTradeNo(), "R" + stamp(), f.amount(), o.amount(), "联调测试退款"));
        return steps;
    }

    public List<Step> payBill(LocalDate date) {
        List<Step> steps = new ArrayList<>();
        step(steps, "pay.bill", () -> pay.bill(date == null ? LocalDate.now() : date));
        return steps;
    }

    // ------------------------------------------------------------------ 发票

    public record InvoiceForm(String buyerType, String buyerName, String buyerTaxNo) {}

    /** 开一张示例门诊发票（诊查费 + 西药费，医疗服务免税）。 */
    public List<Step> invoiceIssue(InvoiceForm f) {
        if (f.buyerName() == null || f.buyerName().isBlank()) throw new BizException("error.validation", "buyerName");
        List<EInvoiceClient.Item> items = List.of(
                new EInvoiceClient.Item("*医疗服务*门诊诊查费", null, "次", BigDecimal.ONE, new BigDecimal("15.00"), new BigDecimal("15.00"), BigDecimal.ZERO),
                new EInvoiceClient.Item("*医疗服务*西药费", null, "项", BigDecimal.ONE, new BigDecimal("36.80"), new BigDecimal("36.80"), BigDecimal.ZERO));
        List<Step> steps = new ArrayList<>();
        step(steps, "einv.issue", () -> einv.issue(new EInvoiceClient.IssueRequest("INV" + stamp(), f.buyerType() == null ? "PERSON" : f.buyerType(),
                f.buyerName().trim(), f.buyerTaxNo(), new BigDecimal("51.80"), items, "联调测试", "系统")));
        return steps;
    }

    public record RedForm(String invoiceNo, String reason) {}

    public List<Step> invoiceRed(RedForm f) {
        List<Step> steps = new ArrayList<>();
        step(steps, "einv.red", () -> einv.red(f.invoiceNo(), "RED" + stamp(), f.reason()));
        return steps;
    }
}
