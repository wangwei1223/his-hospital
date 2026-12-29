package com.his.sim.exam;

import com.his.ext.ExtSystem;
import com.his.sim.Simulator;
import org.springframework.stereotype.Component;

/** 检验系统（LIS）模拟服务：报文处理见 {@link ExamSimEngine}。 */
@Component
public class LabSimulator implements Simulator {
    private final ExamSimEngine engine;

    public LabSimulator(ExamSimEngine engine) { this.engine = engine; }

    @Override public ExtSystem system() { return ExtSystem.LIS; }

    @Override public String handle(String interfaceCode, String requestBody) { return engine.handle(ExtSystem.LIS, interfaceCode, requestBody); }

    @Override public String errorResponse(String requestBody, String code, String message) {
        return engine.errorResponse(ExtSystem.LIS, requestBody, code, message);
    }
}
