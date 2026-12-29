package com.his.ext;

import org.springframework.stereotype.Component;

import java.util.function.Function;

/**
 * 调用外部系统的统一入口：模式检查、计时、结果判定、写接口日志、异常归一。
 * 各系统的客户端只负责组装报文和解析应答。
 */
@Component
public class ExtInvoker {
    private final ExtProperties props;
    private final ExtTransport transport;
    private final ExtCallLogService logs;

    public ExtInvoker(ExtProperties props, ExtTransport transport, ExtCallLogService logs) {
        this.props = props; this.transport = transport; this.logs = logs;
    }

    /** 应答判定结果：业务成功与否、错误码、错误信息。 */
    public record Verdict(boolean ok, String code, String msg) {
        public static Verdict success() { return new Verdict(true, null, null); }
    }

    public record Call(ExtSystem system, String interfaceCode, String bizType, String bizKey, String msgId) {}

    /**
     * 发送并判定。业务失败抛 {@link ExtCallException}（failed），超时抛 uncertain 异常。
     * @return 应答报文（已判定成功）
     */
    public String call(Call c, String request, Function<String, Verdict> judge) {
        if (!props.isSim(c.system())) throw ExtCallException.notConfigured(c.system());
        long t0 = System.nanoTime();
        String response = null;
        Verdict v;
        try {
            response = transport.send(c.system(), c.interfaceCode(), request);
            v = judge.apply(response);
        } catch (ExtTransport.TimeoutException e) {
            v = new Verdict(false, "TIMEOUT", "timeout");
            log(c, request, null, v, t0);
            throw ExtCallException.timeout(c.system());
        } catch (RuntimeException e) {
            v = new Verdict(false, "ERROR", e.getClass().getSimpleName() + ": " + e.getMessage());
            log(c, request, response, v, t0);
            throw ExtCallException.failed(c.system(), "ERROR", e.getMessage());
        }
        log(c, request, response, v, t0);
        if (!v.ok()) throw ExtCallException.failed(c.system(), v.code(), v.msg());
        return response;
    }

    /** 记录对方回调（入站）。 */
    public void logInbound(ExtSystem system, String interfaceCode, String bizKey, String request, String response,
                           boolean ok, String errMsg, long t0) {
        logs.record(new ExtCallLogService.Entry(system, "IN", interfaceCode, null, bizKey, null, ok, ok ? null : "REJECTED",
                errMsg, (System.nanoTime() - t0) / 1_000_000, request, response));
    }

    private void log(Call c, String req, String resp, Verdict v, long t0) {
        logs.record(new ExtCallLogService.Entry(c.system(), "OUT", c.interfaceCode(), c.bizType(), c.bizKey(), c.msgId(),
                v.ok(), v.code(), v.msg(), (System.nanoTime() - t0) / 1_000_000, req, resp));
    }
}
