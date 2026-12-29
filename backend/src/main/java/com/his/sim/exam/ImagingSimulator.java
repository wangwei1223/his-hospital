package com.his.sim.exam;

import com.his.ext.ExtSystem;
import com.his.sim.Simulator;
import org.springframework.stereotype.Component;

/** 影像系统（PACS/RIS）模拟服务：报文处理见 {@link ExamSimEngine}。 */
@Component
public class ImagingSimulator implements Simulator {
    private final ExamSimEngine engine;

    public ImagingSimulator(ExamSimEngine engine) { this.engine = engine; }

    @Override public ExtSystem system() { return ExtSystem.PACS; }

    @Override public String handle(String interfaceCode, String requestBody) { return engine.handle(ExtSystem.PACS, interfaceCode, requestBody); }

    @Override public String errorResponse(String requestBody, String code, String message) {
        return engine.errorResponse(ExtSystem.PACS, requestBody, code, message);
    }
}
