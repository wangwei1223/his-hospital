package com.his.ext.einvoice;

import com.his.ext.ExtInvoker;
import com.his.ext.ExtProperties;
import com.his.ext.ExtSigner;
import com.his.ext.ExtSystem;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/**
 * 数电发票平台客户端：开具（蓝票）、全额红冲、查询。
 * 报文：公共参数（app_id、seller_tax_no、nonce_str、timestamp）+ biz_content（业务 JSON 字符串），整体签名。
 * 开票以请求流水号幂等：超时后用同一流水号查询或重发，不会重复开票。
 */
@Component
public class EInvoiceClient {
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final ExtInvoker invoker;
    private final ExtSigner signer;
    private final ExtProperties props;
    private final JsonMapper json;

    public EInvoiceClient(ExtInvoker invoker, ExtSigner signer, ExtProperties props, JsonMapper json) {
        this.invoker = invoker; this.signer = signer; this.props = props; this.json = json;
    }

    /** @param taxRate 税率；医疗服务免税填 0 */
    public record Item(String name, String spec, String unit, BigDecimal qty, BigDecimal price, BigDecimal amount, BigDecimal taxRate) {}

    /**
     * @param requestNo 开票请求流水号（院内唯一，幂等键）
     * @param buyerType PERSON 个人 / ORG 单位（单位需税号）
     */
    public record IssueRequest(String requestNo, String buyerType, String buyerName, String buyerTaxNo, BigDecimal totalAmount,
                               List<Item> items, String remark, String drawer) {}

    /** @param status ISSUED 已开具 / RED 已红冲；type BLUE 蓝票 / RED 红票 */
    public record Invoice(String requestNo, String invoiceNo, String type, String status, String origInvoiceNo, BigDecimal totalAmount,
                          BigDecimal taxAmount, LocalDateTime issuedAt, String fileUrl) {}

    public Invoice issue(IssueRequest r) {
        ObjectNode biz = json.createObjectNode().put("invoice_req_no", r.requestNo()).put("buyer_type", r.buyerType())
                .put("buyer_name", r.buyerName()).put("buyer_tax_no", r.buyerTaxNo()).put("total_amount", r.totalAmount())
                .put("remark", r.remark()).put("drawer", r.drawer());
        ArrayNode items = biz.putArray("items");
        for (Item i : r.items()) {
            items.add(json.createObjectNode().put("name", i.name()).put("spec", i.spec()).put("unit", i.unit()).put("qty", i.qty())
                    .put("price", i.price()).put("amount", i.amount()).put("tax_rate", i.taxRate()));
        }
        return invoice(call("einv.issue", biz, r.requestNo()));
    }

    /** 全额红冲。redRequestNo 为红冲请求流水号（幂等键）。 */
    public Invoice red(String origInvoiceNo, String redRequestNo, String reason) {
        ObjectNode biz = json.createObjectNode().put("red_req_no", redRequestNo).put("orig_invoice_no", origInvoiceNo).put("reason", reason);
        return invoice(call("einv.red", biz, redRequestNo));
    }

    /** 按请求流水号查询；未开具返回 null。 */
    public Invoice query(String requestNo) {
        JsonNode r = call("einv.query", json.createObjectNode().put("invoice_req_no", requestNo), requestNo);
        return r.path("invoice_no").isMissingNode() || r.path("invoice_no").isNull() ? null : invoice(r);
    }

    private JsonNode call(String op, ObjectNode biz, String bizKey) {
        ObjectNode req = json.createObjectNode().put("app_id", props.einvoice().appId()).put("seller_tax_no", props.einvoice().sellerTaxNo())
                .put("nonce_str", UUID.randomUUID().toString().replace("-", "")).put("timestamp", LocalDateTime.now().format(TIME))
                .put("biz_content", json.writeValueAsString(biz));
        signer.signed(ExtSystem.EINVOICE, req);
        String resp = invoker.call(new ExtInvoker.Call(ExtSystem.EINVOICE, op, "INVOICE", bizKey, req.path("nonce_str").asString()),
                json.writeValueAsString(req), body -> {
                    JsonNode n = json.readTree(body);
                    if (!"0000".equals(n.path("code").asString())) return new ExtInvoker.Verdict(false, n.path("code").asString(), n.path("msg").asString());
                    if (!signer.verify(ExtSystem.EINVOICE, n)) return new ExtInvoker.Verdict(false, "SIGN_ERROR", "应答签名校验失败");
                    return ExtInvoker.Verdict.success();
                });
        String content = json.readTree(resp).path("biz_content").asString("{}");
        return json.readTree(content);
    }

    private static Invoice invoice(JsonNode n) {
        return new Invoice(n.path("invoice_req_no").asString(null), n.path("invoice_no").asString(), n.path("invoice_type").asString(),
                n.path("status").asString(), n.path("orig_invoice_no").asString(null), n.path("total_amount").decimalValue(),
                n.path("tax_amount").decimalValue(), LocalDateTime.parse(n.path("issued_at").asString(), TIME), n.path("file_url").asString(null));
    }
}
