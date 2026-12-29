package com.his.ext.exam;

import com.his.common.exception.BizException;
import com.his.ext.ExtInvoker;
import com.his.ext.ExtSystem;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * LIS/PACS 发来的消息（状态变更 ORM^O01、报告 ORU^R01）。模拟模式下由模拟服务直接调用 {@link #handle}；
 * 接真实系统时由 MLLP 监听或 HTTP 接口转交到这里。应答 HL7 ACK：AA 已处理 / AE 处理失败（对方重发）。
 */
@Slf4j
@Component
public class ExamInbound {
    private final ExtInvoker invoker;
    private final List<ExamListener> listeners;

    public ExamInbound(ExtInvoker invoker, List<ExamListener> listeners) { this.invoker = invoker; this.listeners = listeners; }

    public String handle(ExtSystem source, String body) {
        long t0 = System.nanoTime();
        String type = "UNKNOWN", ctrl = "", reqNo = null, err = null;
        try {
            Hl7.Msg m = Hl7.parse(body);
            type = m.type();
            ctrl = m.controlId();
            ExamGateway.Event e = ExamGateway.decode(source, m);
            if (e == null) err = "不支持的消息：" + type;
            else {
                reqNo = e.reqNo();
                for (ExamListener l : listeners) l.onEvent(e);
            }
        } catch (BizException e) {
            err = e.getMessage();
        } catch (RuntimeException e) {
            log.warn("Exam message handling failed for {}", reqNo, e);
            err = "处理失败：" + e.getClass().getSimpleName();
        }
        String trigger = type.contains("^") ? type.substring(type.indexOf('^') + 1) : "";
        String ack = Hl7.ack(ExamGateway.HIS_APP, source.name(), ctrl, err == null ? "AA" : "AE", err, trigger);
        invoker.logInbound(source, type, reqNo, body, ack, err == null, err, t0);
        return ack;
    }
}
