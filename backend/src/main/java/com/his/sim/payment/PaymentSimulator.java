package com.his.sim.payment;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.his.common.exception.BizException;
import com.his.ext.ExtProperties;
import com.his.ext.ExtSigner;
import com.his.ext.ExtSystem;
import com.his.ext.payment.PaymentNotifyHandler;
import com.his.sim.SimSettings;
import com.his.sim.Simulator;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * 支付模拟服务（聚合支付）。
 * <ul>
 *   <li>扫码：下单后 NOTPAY；按参数自动支付成功，或在"接口管理"页手动模拟支付/失败</li>
 *   <li>付款码：10–15 开头微信、25–30 支付宝、62 银联；尾号 0000 余额不足，尾号 1111 需输密码（数秒后成功），其余立即成功</li>
 *   <li>支付成功后异步通知，失败按 5/15/30 秒重发三次</li>
 * </ul>
 */
@Slf4j
@Component
public class PaymentSimulator implements Simulator {
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final int[] RETRY_SECONDS = {5, 15, 30};

    private final JsonMapper json;
    private final ExtSigner signer;
    private final ExtProperties props;
    private final SimSettings settings;
    private final SimPay.OrderMapper orders;
    private final SimPay.RefundMapper refunds;
    private final PaymentNotifyHandler notifyHandler;
    private final TransactionTemplate tx;
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "sim-pay");
        t.setDaemon(true);
        return t;
    });

    public PaymentSimulator(JsonMapper json, ExtSigner signer, ExtProperties props, SimSettings settings, SimPay.OrderMapper orders,
                            SimPay.RefundMapper refunds, @Lazy PaymentNotifyHandler notifyHandler, PlatformTransactionManager tm) {
        this.json = json; this.signer = signer; this.props = props; this.settings = settings; this.orders = orders;
        this.refunds = refunds; this.notifyHandler = notifyHandler;
        this.tx = new TransactionTemplate(tm);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @PreDestroy
    void shutdown() { scheduler.shutdownNow(); }

    @Override public ExtSystem system() { return ExtSystem.PAYMENT; }

    static final class Fail extends RuntimeException {
        final String code;
        Fail(String code, String msg) { super(msg, null, false, false); this.code = code; }
    }

    @Override
    public String handle(String op, String body) {
        JsonNode r;
        try { r = json.readTree(body); } catch (RuntimeException e) { return errorResponse(body, "PARAM_ERROR", "报文格式错误"); }
        if (!signer.verify(ExtSystem.PAYMENT, r)) return errorResponse(body, "SIGNERROR", "签名错误");
        if (!props.payment().merchantId().equals(r.path("mch_id").asString())) return errorResponse(body, "MCHID_NOT_EXIST", "商户号不存在");
        try {
            ObjectNode out = tx.execute(s -> switch (op) {
                case "pay.native" -> createNative(r);
                case "pay.micropay" -> micropay(r);
                case "pay.query" -> orderOut(order(r.path("out_trade_no").asString()));
                case "pay.close" -> close(r);
                case "pay.refund" -> refund(r);
                case "pay.refundquery" -> refundOut(refundByNo(r.path("out_refund_no").asString()));
                case "pay.bill" -> bill(r);
                default -> throw new Fail("NOT_SUPPORTED", "不支持的接口：" + op);
            });
            out.put("return_code", "SUCCESS").put("return_msg", "OK");
            if (!out.has("result_code")) out.put("result_code", "SUCCESS");
            return sign(out);
        } catch (Fail f) {
            return sign(json.createObjectNode().put("return_code", "SUCCESS").put("return_msg", "OK").put("result_code", "FAIL")
                    .put("err_code", f.code).put("err_code_des", f.getMessage()));
        }
    }

    @Override
    public String errorResponse(String body, String code, String message) {
        return sign(json.createObjectNode().put("return_code", "SUCCESS").put("return_msg", "OK").put("result_code", "FAIL")
                .put("err_code", code).put("err_code_des", message));
    }

    private String sign(ObjectNode n) {
        n.put("mch_id", props.payment().merchantId()).put("nonce_str", UUID.randomUUID().toString().replace("-", ""));
        return json.writeValueAsString(signer.signed(ExtSystem.PAYMENT, n));
    }

    private static String newNo(String p) { return p + LocalDateTime.now().format(TIME) + ThreadLocalRandom.current().nextInt(100000, 1000000); }

    private SimPay.Order order(String outTradeNo) {
        SimPay.Order o = orders.selectOne(new LambdaQueryWrapper<SimPay.Order>().eq(SimPay.Order::getOutTradeNo, outTradeNo));
        if (o == null) throw new Fail("ORDERNOTEXIST", "订单不存在：" + outTradeNo);
        // 扫码订单过期未付自动关闭
        if ("NOTPAY".equals(o.getState()) && o.getExpireAt() != null && o.getExpireAt().isBefore(LocalDateTime.now())) {
            o.setState("CLOSED");
            orders.updateById(o);
        }
        return o;
    }

    private SimPay.Order newOrder(JsonNode r, String type) {
        String no = r.path("out_trade_no").asString("");
        long fee = r.path("total_fee").asLong(0);
        if (no.isBlank() || no.length() > 32) throw new Fail("PARAM_ERROR", "商户订单号为空或超长");
        if (fee <= 0 || fee > 100_000_000L) throw new Fail("PARAM_ERROR", "金额不正确");
        if (orders.exists(new LambdaQueryWrapper<SimPay.Order>().eq(SimPay.Order::getOutTradeNo, no))) throw new Fail("OUT_TRADE_NO_USED", "商户订单号重复");
        SimPay.Order o = new SimPay.Order();
        o.setMchId(r.path("mch_id").asString()); o.setOutTradeNo(no); o.setTradeNo(newNo("SP")); o.setTradeType(type);
        o.setTotalFee(fee); o.setRefundFeeTotal(0L); o.setBody(r.path("body").asString(null)); o.setNotifyStatus("NONE"); o.setNotifyCount(0);
        return o;
    }

    private ObjectNode createNative(JsonNode r) {
        SimPay.Order o = newOrder(r, "NATIVE");
        o.setState("NOTPAY");
        String exp = r.path("time_expire").asString("");
        o.setExpireAt(exp.isBlank() ? LocalDateTime.now().plusHours(2) : LocalDateTime.parse(exp, TIME));
        orders.insert(o);
        int auto = settings.integer(ExtSystem.PAYMENT, "autoPaySeconds");
        if (auto > 0) later(auto, () -> pay(o.getTradeNo(), "WECHAT"));
        return orderOut(o).put("code_url", "simpay://pay/" + o.getTradeNo());
    }

    private ObjectNode micropay(JsonNode r) {
        String code = r.path("auth_code").asString("");
        String channel = channelOf(code);
        if (channel == null) throw new Fail("AUTH_CODE_INVALID", "付款码无效");
        SimPay.Order o = newOrder(r, "MICROPAY");
        o.setChannel(channel);
        if (code.endsWith("0000")) {
            // 失败的订单在支付平台保留（可查询到 PAYERROR），所以不能用异常回滚
            o.setState("PAYERROR"); o.setErrCode("NOTENOUGH");
            orders.insert(o);
            return orderOut(o).put("result_code", "FAIL").put("err_code", "NOTENOUGH").put("err_code_des", "用户余额不足");
        }
        if (code.endsWith("1111")) {
            o.setState("USERPAYING");
            orders.insert(o);
            later(8, () -> pay(o.getTradeNo(), channel));
            return orderOut(o).put("result_code", "USERPAYING");
        }
        o.setState("SUCCESS"); o.setPaidAt(LocalDateTime.now()); o.setNotifyStatus("PENDING");
        orders.insert(o);
        scheduleNotify(o.getTradeNo(), 0);
        return orderOut(o);
    }

    static String channelOf(String code) {
        if (!code.matches("\\d{16,24}")) return null;
        int p = Integer.parseInt(code.substring(0, 2));
        if (p >= 10 && p <= 15 && code.length() == 18) return "WECHAT";
        if (p >= 25 && p <= 30) return "ALIPAY";
        if (p == 62 && code.length() == 19) return "UNIONPAY";
        return null;
    }

    private ObjectNode close(JsonNode r) {
        SimPay.Order o = order(r.path("out_trade_no").asString());
        if ("SUCCESS".equals(o.getState()) || "REFUND".equals(o.getState())) throw new Fail("ORDERPAID", "订单已支付，不能关闭");
        if (!"CLOSED".equals(o.getState())) { o.setState("CLOSED"); orders.updateById(o); }
        return json.createObjectNode();
    }

    private ObjectNode refund(JsonNode r) {
        String refundNo = r.path("out_refund_no").asString("");
        SimPay.Refund existing = refunds.selectOne(new LambdaQueryWrapper<SimPay.Refund>().eq(SimPay.Refund::getOutRefundNo, refundNo));
        if (existing != null) return refundOut(existing);
        SimPay.Order o = order(r.path("out_trade_no").asString());
        if (!"SUCCESS".equals(o.getState()) && !"REFUND".equals(o.getState())) throw new Fail("TRADE_STATE_ERROR", "订单未支付，不能退款");
        long fee = r.path("refund_fee").asLong(0);
        if (r.path("total_fee").asLong(-1) != o.getTotalFee()) throw new Fail("PARAM_ERROR", "订单金额不符");
        if (fee <= 0 || o.getRefundFeeTotal() + fee > o.getTotalFee()) throw new Fail("REFUND_FEE_INVALID", "退款金额超过可退金额");
        SimPay.Refund f = new SimPay.Refund();
        f.setOutTradeNo(o.getOutTradeNo()); f.setOutRefundNo(refundNo); f.setRefundId(newNo("SR")); f.setRefundFee(fee);
        f.setReason(r.path("refund_desc").asString(null)); f.setStatus("SUCCESS"); f.setRefundedAt(LocalDateTime.now());
        refunds.insert(f);
        o.setRefundFeeTotal(o.getRefundFeeTotal() + fee);
        o.setState("REFUND");
        orders.updateById(o);
        return refundOut(f);
    }

    private SimPay.Refund refundByNo(String no) {
        SimPay.Refund f = refunds.selectOne(new LambdaQueryWrapper<SimPay.Refund>().eq(SimPay.Refund::getOutRefundNo, no));
        if (f == null) throw new Fail("REFUNDNOTEXIST", "退款单不存在：" + no);
        return f;
    }

    private ObjectNode bill(JsonNode r) {
        LocalDate d = LocalDate.parse(r.path("bill_date").asString());
        if (!d.isBefore(LocalDate.now().plusDays(1))) throw new Fail("BILL_NOT_EXIST", "账单未生成");
        ArrayNode list = json.createArrayNode();
        for (SimPay.Order o : orders.selectList(new LambdaQueryWrapper<SimPay.Order>().ge(SimPay.Order::getPaidAt, d.atStartOfDay())
                .lt(SimPay.Order::getPaidAt, d.plusDays(1).atStartOfDay()).orderByAsc(SimPay.Order::getPaidAt))) {
            list.add(json.createObjectNode().put("trade_time", o.getPaidAt().format(TIME)).put("type", "PAY").put("out_trade_no", o.getOutTradeNo())
                    .put("trade_no", o.getTradeNo()).put("channel", o.getChannel()).put("amount", o.getTotalFee()));
        }
        for (SimPay.Refund f : refunds.selectList(new LambdaQueryWrapper<SimPay.Refund>().ge(SimPay.Refund::getRefundedAt, d.atStartOfDay())
                .lt(SimPay.Refund::getRefundedAt, d.plusDays(1).atStartOfDay()).orderByAsc(SimPay.Refund::getRefundedAt))) {
            SimPay.Order o = orders.selectOne(new LambdaQueryWrapper<SimPay.Order>().eq(SimPay.Order::getOutTradeNo, f.getOutTradeNo()));
            list.add(json.createObjectNode().put("trade_time", f.getRefundedAt().format(TIME)).put("type", "REFUND").put("out_trade_no", f.getOutTradeNo())
                    .put("trade_no", o == null ? null : o.getTradeNo()).put("out_refund_no", f.getOutRefundNo())
                    .put("channel", o == null ? null : o.getChannel()).put("amount", -f.getRefundFee()));
        }
        ObjectNode out = json.createObjectNode().put("bill_date", d.toString()).put("count", list.size());
        out.set("records", list);
        return out;
    }

    private ObjectNode orderOut(SimPay.Order o) {
        return json.createObjectNode().put("out_trade_no", o.getOutTradeNo()).put("trade_no", o.getTradeNo()).put("trade_type", o.getTradeType())
                .put("trade_state", o.getState()).put("channel", o.getChannel()).put("total_fee", o.getTotalFee())
                .put("refund_fee_total", o.getRefundFeeTotal()).put("time_end", o.getPaidAt() == null ? null : o.getPaidAt().format(TIME));
    }

    private ObjectNode refundOut(SimPay.Refund f) {
        return json.createObjectNode().put("out_trade_no", f.getOutTradeNo()).put("out_refund_no", f.getOutRefundNo()).put("refund_id", f.getRefundId())
                .put("refund_fee", f.getRefundFee()).put("refund_status", f.getStatus())
                .put("refund_success_time", f.getRefundedAt() == null ? null : f.getRefundedAt().format(TIME));
    }

    // ------------------------------------------------------------------ 模拟"用户"操作与通知

    private void later(int seconds, Runnable r) {
        scheduler.schedule(() -> {
            try { r.run(); } catch (RuntimeException e) { log.warn("sim-pay task failed", e); }
        }, seconds, TimeUnit.SECONDS);
    }

    /** 模拟用户完成支付（自动支付或在管理页点击）。 */
    public void pay(String tradeNo, String channel) {
        Boolean changed = tx.execute(s -> {
            SimPay.Order o = byTradeNo(tradeNo);
            if (!"NOTPAY".equals(o.getState()) && !"USERPAYING".equals(o.getState())) return false;
            if (o.getExpireAt() != null && o.getExpireAt().isBefore(LocalDateTime.now())) return false;
            o.setState("SUCCESS"); o.setPaidAt(LocalDateTime.now());
            if (o.getChannel() == null) o.setChannel(channel);
            o.setNotifyStatus("PENDING");
            orders.updateById(o);
            return true;
        });
        if (Boolean.TRUE.equals(changed)) scheduleNotify(tradeNo, 0);
    }

    /** 模拟用户支付失败（取消输入密码等）。 */
    public void fail(String tradeNo) {
        tx.executeWithoutResult(s -> {
            SimPay.Order o = byTradeNo(tradeNo);
            if (!"NOTPAY".equals(o.getState()) && !"USERPAYING".equals(o.getState())) throw new BizException("sim.payStateInvalid", o.getState());
            o.setState("PAYERROR"); o.setErrCode("USER_CANCEL");
            orders.updateById(o);
        });
    }

    private SimPay.Order byTradeNo(String tradeNo) {
        SimPay.Order o = orders.selectOne(new LambdaQueryWrapper<SimPay.Order>().eq(SimPay.Order::getTradeNo, tradeNo));
        if (o == null) throw BizException.notFound("simPayOrder");
        return o;
    }

    private void scheduleNotify(String tradeNo, int attempt) {
        int delay = attempt == 0 ? settings.integer(ExtSystem.PAYMENT, "notifyDelaySeconds") : RETRY_SECONDS[attempt - 1];
        later(delay, () -> sendNotify(tradeNo, attempt));
    }

    private void sendNotify(String tradeNo, int attempt) {
        SimPay.Order o = byTradeNo(tradeNo);
        ObjectNode n = json.createObjectNode().put("out_trade_no", o.getOutTradeNo()).put("trade_no", o.getTradeNo())
                .put("trade_state", o.getState()).put("channel", o.getChannel()).put("total_fee", o.getTotalFee())
                .put("time_end", o.getPaidAt() == null ? null : o.getPaidAt().format(TIME));
        String resp = notifyHandler.handle(sign(n));
        boolean ok = "SUCCESS".equals(json.readTree(resp).path("return_code").asString());
        tx.executeWithoutResult(s -> {
            SimPay.Order x = byTradeNo(tradeNo);
            x.setNotifyCount(x.getNotifyCount() + 1);
            x.setNotifyStatus(ok ? "SUCCESS" : attempt >= RETRY_SECONDS.length ? "FAILED" : "PENDING");
            orders.updateById(x);
        });
        if (!ok && attempt < RETRY_SECONDS.length) scheduleNotify(tradeNo, attempt + 1);
    }

    public List<SimPay.Order> recent(int limit) {
        return orders.selectList(new LambdaQueryWrapper<SimPay.Order>().orderByDesc(SimPay.Order::getCreatedAt).last("LIMIT " + Math.min(limit, 200)));
    }
}
