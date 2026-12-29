package com.his.ext.payment;

import com.his.ext.ExtInvoker;
import com.his.ext.ExtProperties;
import com.his.ext.ExtSigner;
import com.his.ext.ExtSystem;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 移动支付网关（聚合支付模型）：扫码下单（患者扫码）、付款码支付（收银员扫患者付款码）、查询、关单、退款、对账单。
 * 金额对外用元（BigDecimal），报文内用分。结果以异步通知为准，通知丢失时用 query 主动查询。
 */
@Component
public class PaymentGateway {
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private final ExtInvoker invoker;
    private final ExtSigner signer;
    private final ExtProperties props;
    private final JsonMapper json;

    public PaymentGateway(ExtInvoker invoker, ExtSigner signer, ExtProperties props, JsonMapper json) {
        this.invoker = invoker; this.signer = signer; this.props = props; this.json = json;
    }

    /**
     * @param state NOTPAY 未支付 / USERPAYING 用户支付中（输入密码）/ SUCCESS 成功 / PAYERROR 失败 / CLOSED 已关闭 / REFUND 有退款
     * @param channel WECHAT / ALIPAY / UNIONPAY
     */
    public record PayOrder(String outTradeNo, String tradeNo, String state, String channel, BigDecimal amount,
                           BigDecimal refundedAmount, LocalDateTime paidAt, String codeUrl) {}
    public record RefundResult(String outRefundNo, String refundId, String outTradeNo, BigDecimal amount, String state, LocalDateTime refundedAt) {}
    /** @param type PAY / REFUND（退款金额为负） */
    public record BillRecord(LocalDateTime tradeTime, String type, String outTradeNo, String tradeNo, String outRefundNo,
                             String channel, BigDecimal amount) {}

    public static long fen(BigDecimal yuan) { return yuan.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact(); }
    public static BigDecimal yuan(long fen) { return BigDecimal.valueOf(fen, 2); }

    /** 扫码下单：返回二维码内容，患者扫码支付。 */
    public PayOrder nativePay(String outTradeNo, BigDecimal amount, String subject, int expireMinutes) {
        ObjectNode r = req().put("out_trade_no", outTradeNo).put("total_fee", fen(amount)).put("body", subject)
                .put("time_expire", LocalDateTime.now().plusMinutes(expireMinutes).format(TIME));
        return order(call("pay.native", r, outTradeNo));
    }

    /** 付款码支付。用户需要输入密码时返回 USERPAYING，须轮询 query 直到终态。 */
    public PayOrder micropay(String outTradeNo, BigDecimal amount, String subject, String authCode) {
        ObjectNode r = req().put("out_trade_no", outTradeNo).put("total_fee", fen(amount)).put("body", subject).put("auth_code", authCode);
        return order(call("pay.micropay", r, outTradeNo));
    }

    public PayOrder query(String outTradeNo) { return order(call("pay.query", req().put("out_trade_no", outTradeNo), outTradeNo)); }

    /** 关单：未支付的订单不再允许支付（超时、患者改用现金时调用）。 */
    public void close(String outTradeNo) { call("pay.close", req().put("out_trade_no", outTradeNo), outTradeNo); }

    /** 退款（可部分退）。同一个退款单号重复提交返回同一结果。 */
    public RefundResult refund(String outTradeNo, String outRefundNo, BigDecimal refundAmount, BigDecimal totalAmount, String reason) {
        ObjectNode r = req().put("out_trade_no", outTradeNo).put("out_refund_no", outRefundNo).put("refund_fee", fen(refundAmount))
                .put("total_fee", fen(totalAmount)).put("refund_desc", reason);
        return refundResult(call("pay.refund", r, outRefundNo));
    }

    public RefundResult refundQuery(String outRefundNo) { return refundResult(call("pay.refundquery", req().put("out_refund_no", outRefundNo), outRefundNo)); }

    /** 下载对账单（某日的支付与退款流水），用于日结对账。 */
    public List<BillRecord> bill(LocalDate date) {
        JsonNode r = call("pay.bill", req().put("bill_date", date.toString()), date.toString());
        List<BillRecord> out = new ArrayList<>();
        for (JsonNode x : r.path("records")) {
            out.add(new BillRecord(LocalDateTime.parse(x.path("trade_time").asString(), TIME), x.path("type").asString(),
                    x.path("out_trade_no").asString(), x.path("trade_no").asString(), x.path("out_refund_no").asString(null),
                    x.path("channel").asString(), yuan(x.path("amount").asLong())));
        }
        return out;
    }

    private ObjectNode req() {
        return json.createObjectNode().put("mch_id", props.payment().merchantId()).put("nonce_str", UUID.randomUUID().toString().replace("-", ""))
                .put("timestamp", LocalDateTime.now().format(TIME));
    }

    private JsonNode call(String op, ObjectNode r, String bizKey) {
        signer.signed(ExtSystem.PAYMENT, r);
        String resp = invoker.call(new ExtInvoker.Call(ExtSystem.PAYMENT, op, "PAYMENT", bizKey, r.path("nonce_str").asString()),
                json.writeValueAsString(r), body -> {
                    JsonNode n = json.readTree(body);
                    if (!"SUCCESS".equals(n.path("return_code").asString())) return new ExtInvoker.Verdict(false, "RETURN_FAIL", n.path("return_msg").asString());
                    if (!signer.verify(ExtSystem.PAYMENT, n)) return new ExtInvoker.Verdict(false, "SIGN_ERROR", "应答签名校验失败");
                    if ("FAIL".equals(n.path("result_code").asString()))
                        return new ExtInvoker.Verdict(false, n.path("err_code").asString(), n.path("err_code_des").asString());
                    return ExtInvoker.Verdict.success();
                });
        return json.readTree(resp);
    }

    private static PayOrder order(JsonNode n) {
        return new PayOrder(n.path("out_trade_no").asString(), n.path("trade_no").asString(null), n.path("trade_state").asString(),
                n.path("channel").asString(null), yuan(n.path("total_fee").asLong()), yuan(n.path("refund_fee_total").asLong(0)),
                n.hasNonNull("time_end") ? LocalDateTime.parse(n.get("time_end").asString(), TIME) : null, n.path("code_url").asString(null));
    }

    private static RefundResult refundResult(JsonNode n) {
        return new RefundResult(n.path("out_refund_no").asString(), n.path("refund_id").asString(null), n.path("out_trade_no").asString(),
                yuan(n.path("refund_fee").asLong()), n.path("refund_status").asString(),
                n.hasNonNull("refund_success_time") ? LocalDateTime.parse(n.get("refund_success_time").asString(), TIME) : null);
    }
}
