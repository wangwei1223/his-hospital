package com.his.ext.payment;

import com.his.ext.ExtInvoker;
import com.his.ext.ExtSigner;
import com.his.ext.ExtSystem;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 支付结果异步通知。免登录地址 /api/public/pay/notify，以签名校验保证来源可信；
 * 模拟模式下由支付模拟服务直接调用 {@link #handle}。
 */
@Slf4j
@RestController
public class PaymentNotifyHandler {
    private final ExtSigner signer;
    private final ExtInvoker invoker;
    private final JsonMapper json;
    private final List<PaymentListener> listeners;

    public PaymentNotifyHandler(ExtSigner signer, ExtInvoker invoker, JsonMapper json, List<PaymentListener> listeners) {
        this.signer = signer; this.invoker = invoker; this.json = json; this.listeners = listeners;
    }

    @PostMapping(value = "/api/public/pay/notify", produces = "application/json")
    public String notify(@RequestBody String body) { return handle(body); }

    /** @return SUCCESS 应答；验签失败或业务处理失败返回 FAIL（对方会重发）。 */
    public String handle(String body) {
        long t0 = System.nanoTime();
        String bizKey = null;
        String result;
        String err = null;
        try {
            JsonNode n = json.readTree(body);
            bizKey = n.path("out_trade_no").asString(null);
            if (!signer.verify(ExtSystem.PAYMENT, n)) {
                err = "签名校验失败";
            } else {
                var notice = new PaymentListener.PaymentNotice(bizKey, n.path("trade_no").asString(null), n.path("trade_state").asString(),
                        n.path("channel").asString(null), PaymentGateway.yuan(n.path("total_fee").asLong()),
                        n.hasNonNull("time_end") ? LocalDateTime.parse(n.get("time_end").asString(), PaymentGateway.TIME) : null);
                for (PaymentListener l : listeners) l.onPaid(notice);
            }
        } catch (RuntimeException e) {
            log.warn("Payment notify handling failed for {}", bizKey, e);
            err = "处理失败：" + e.getClass().getSimpleName();
        }
        result = json.writeValueAsString(json.createObjectNode().put("return_code", err == null ? "SUCCESS" : "FAIL").put("return_msg", err == null ? "OK" : err));
        invoker.logInbound(ExtSystem.PAYMENT, "pay.notify", bizKey, body, result, err == null, err, t0);
        return result;
    }
}
