package com.his.sim;

import com.his.audit.Audited;
import com.his.common.api.ApiResult;
import com.his.common.api.PageQuery;
import com.his.common.api.PageResult;
import com.his.ext.ExtSystem;
import com.his.sim.einvoice.SimEInvoice;
import com.his.sim.exam.ExamSimEngine;
import com.his.sim.exam.SimExamOrder;
import com.his.sim.insurance.SimIns;
import com.his.sim.payment.SimPay;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** 模拟服务管理与接口联调演练（INT-01/02/03，LIS/PACS 见 EXM-02）。 */
@RestController
@RequestMapping("/api/sim")
@PreAuthorize("hasAuthority('system:integration')")
public class SimController {
    private final SimConsoleService console;
    private final SimDrillService drill;
    private final ExamSimEngine exam;

    public SimController(SimConsoleService console, SimDrillService drill, ExamSimEngine exam) {
        this.console = console; this.drill = drill; this.exam = exam;
    }

    // ---------------- 医保模拟数据
    @GetMapping("/ins/persons")
    public ApiResult<List<SimIns.Person>> persons() { return ApiResult.ok(console.persons()); }

    @PostMapping("/ins/persons")
    @Audited(action = "CREATE", module = "INTEGRATION", targetType = "SIM_PERSON")
    public ApiResult<SimIns.Person> createPerson(@RequestBody SimConsoleService.PersonForm f) { return ApiResult.ok(console.savePerson(null, f)); }

    @PutMapping("/ins/persons/{id}")
    @Audited(action = "UPDATE", module = "INTEGRATION", targetType = "SIM_PERSON")
    public ApiResult<SimIns.Person> updatePerson(@PathVariable Long id, @RequestBody SimConsoleService.PersonForm f) {
        return ApiResult.ok(console.savePerson(id, f));
    }

    @PostMapping("/ins/persons/{id}/reset")
    @Audited(action = "RESET", module = "INTEGRATION", targetType = "SIM_PERSON")
    public ApiResult<Void> resetPerson(@PathVariable Long id) { console.resetAccumulation(id); return ApiResult.ok(); }

    @GetMapping("/ins/catalog")
    public ApiResult<PageResult<SimIns.CatalogItem>> catalog(PageQuery q, @RequestParam(required = false) String keyword) {
        return ApiResult.ok(console.catalog(q, keyword));
    }

    @PutMapping("/ins/catalog/{id}")
    @Audited(action = "UPDATE", module = "INTEGRATION", targetType = "SIM_CATALOG")
    public ApiResult<SimIns.CatalogItem> saveCatalog(@PathVariable Long id, @RequestBody SimConsoleService.CatalogForm f) {
        return ApiResult.ok(console.saveCatalog(id, f));
    }

    @PostMapping("/ins/catalog/sync")
    @Audited(action = "SYNC", module = "INTEGRATION", targetType = "SIM_CATALOG")
    public ApiResult<SimConsoleService.SyncResult> sync() { return ApiResult.ok(console.syncCatalog()); }

    @GetMapping("/ins/settlements")
    public ApiResult<List<SimIns.Settle>> settlements() { return ApiResult.ok(console.settlements(100)); }

    // ---------------- 支付模拟数据
    @GetMapping("/pay/orders")
    public ApiResult<List<SimPay.Order>> orders() { return ApiResult.ok(console.payOrders(100)); }

    @GetMapping("/pay/refunds")
    public ApiResult<List<SimPay.Refund>> refunds() { return ApiResult.ok(console.refunds(100)); }

    @PostMapping("/pay/orders/{tradeNo}/pay")
    @Audited(action = "SIM_PAY", module = "INTEGRATION", targetType = "SIM_PAY_ORDER")
    public ApiResult<Void> simulatePay(@PathVariable String tradeNo, @RequestParam(defaultValue = "WECHAT") String channel) {
        console.simulatePay(tradeNo, channel);
        return ApiResult.ok();
    }

    @PostMapping("/pay/orders/{tradeNo}/fail")
    @Audited(action = "SIM_FAIL", module = "INTEGRATION", targetType = "SIM_PAY_ORDER")
    public ApiResult<Void> simulateFail(@PathVariable String tradeNo) { console.simulateFail(tradeNo); return ApiResult.ok(); }

    // ---------------- 发票模拟数据
    @GetMapping("/einv/invoices")
    public ApiResult<List<SimEInvoice>> invoices() { return ApiResult.ok(console.invoices(100)); }

    @GetMapping("/einv/invoices/{id}")
    public ApiResult<SimEInvoice> invoice(@PathVariable Long id) { return ApiResult.ok(console.invoice(id)); }

    // ---------------- LIS / PACS 模拟数据（EXM-02）
    @GetMapping("/exam/{system}/orders")
    public ApiResult<List<SimExamOrder>> examOrders(@PathVariable String system) { return ApiResult.ok(exam.list(examSystem(system), 100)); }

    @GetMapping("/exam/orders/{id}")
    public ApiResult<SimExamOrder> examOrder(@PathVariable Long id) { return ApiResult.ok(exam.get(id)); }

    public record ExamActForm(String action, String mode, String reason) {}

    @PostMapping("/exam/orders/{id}/act")
    @Audited(action = "SIM_EXAM", module = "INTEGRATION", targetType = "SIM_EXAM_ORDER")
    public ApiResult<SimExamOrder> examAct(@PathVariable Long id, @RequestBody ExamActForm f) {
        return ApiResult.ok(exam.act(id, f.action(), f.mode(), f.reason()));
    }

    private static ExtSystem examSystem(String code) {
        if ("LIS".equals(code)) return ExtSystem.LIS;
        if ("PACS".equals(code)) return ExtSystem.PACS;
        throw new com.his.common.exception.BizException("error.validation", "system");
    }

    // ---------------- 联调演练（经院内正式客户端调用）
    @PostMapping("/drill/ins/query")
    public ApiResult<List<SimDrillService.Step>> insQuery(@RequestBody SimDrillService.PersonQueryForm f) { return ApiResult.ok(drill.insQuery(f)); }

    @PostMapping("/drill/ins/outpatient")
    @Audited(action = "DRILL", module = "INTEGRATION", targetType = "INSURANCE")
    public ApiResult<List<SimDrillService.Step>> insOutpatient(@RequestBody SimDrillService.OtpDrillForm f) { return ApiResult.ok(drill.insOutpatient(f)); }

    @PostMapping("/drill/ins/cancel")
    @Audited(action = "DRILL", module = "INTEGRATION", targetType = "INSURANCE")
    public ApiResult<List<SimDrillService.Step>> insCancel(@RequestBody SimDrillService.CancelSettleForm f) { return ApiResult.ok(drill.insCancel(f)); }

    @PostMapping("/drill/ins/query-settle")
    public ApiResult<List<SimDrillService.Step>> insQuerySettle(@RequestBody SimDrillService.CancelSettleForm f) { return ApiResult.ok(drill.insQuerySettle(f)); }

    @PostMapping("/drill/ins/recon")
    public ApiResult<List<SimDrillService.Step>> insRecon(@RequestBody SimDrillService.ReconForm f) { return ApiResult.ok(drill.insRecon(f)); }

    @PostMapping("/drill/pay/create")
    @Audited(action = "DRILL", module = "INTEGRATION", targetType = "PAYMENT")
    public ApiResult<List<SimDrillService.Step>> payCreate(@RequestBody SimDrillService.PayForm f) { return ApiResult.ok(drill.payCreate(f)); }

    @PostMapping("/drill/pay/query")
    public ApiResult<List<SimDrillService.Step>> payQuery(@RequestParam String outTradeNo) { return ApiResult.ok(drill.payQuery(outTradeNo)); }

    @PostMapping("/drill/pay/close")
    @Audited(action = "DRILL", module = "INTEGRATION", targetType = "PAYMENT")
    public ApiResult<List<SimDrillService.Step>> payClose(@RequestParam String outTradeNo) { return ApiResult.ok(drill.payClose(outTradeNo)); }

    @PostMapping("/drill/pay/refund")
    @Audited(action = "DRILL", module = "INTEGRATION", targetType = "PAYMENT")
    public ApiResult<List<SimDrillService.Step>> payRefund(@RequestBody SimDrillService.RefundForm f) { return ApiResult.ok(drill.payRefund(f)); }

    @PostMapping("/drill/pay/bill")
    public ApiResult<List<SimDrillService.Step>> payBill(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ApiResult.ok(drill.payBill(date));
    }

    @PostMapping("/drill/einv/issue")
    @Audited(action = "DRILL", module = "INTEGRATION", targetType = "EINVOICE")
    public ApiResult<List<SimDrillService.Step>> invoiceIssue(@RequestBody SimDrillService.InvoiceForm f) { return ApiResult.ok(drill.invoiceIssue(f)); }

    @PostMapping("/drill/einv/red")
    @Audited(action = "DRILL", module = "INTEGRATION", targetType = "EINVOICE")
    public ApiResult<List<SimDrillService.Step>> invoiceRed(@RequestBody SimDrillService.RedForm f) { return ApiResult.ok(drill.invoiceRed(f)); }
}
