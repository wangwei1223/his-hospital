package com.his.sim;

import com.his.ext.ExtSystem;
import com.his.ext.ExtTransport;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 模拟传输：进程内把报文交给对应的模拟服务，按参数注入延时与故障。
 * 报文仍以字符串往返，保证我方的组装与解析代码与接真实接口时一致。
 */
@Component
public class SimTransport implements ExtTransport {
    private final Map<ExtSystem, Simulator> sims;
    private final SimSettings settings;

    public SimTransport(List<Simulator> all, SimSettings settings) {
        this.sims = all.stream().collect(Collectors.toMap(Simulator::system, Function.identity()));
        this.settings = settings;
    }

    @Override
    public String send(ExtSystem system, String interfaceCode, String requestBody) {
        Simulator sim = sims.get(system);
        if (sim == null) throw new IllegalStateException("No simulator for " + system);
        Map<String, String> s = settings.values(system);
        sleep(Integer.parseInt(s.get("latencyMs")));
        boolean fail = false;
        int next = Integer.parseInt(s.get("failNext"));
        if (next > 0) {
            settings.set(system, "failNext", String.valueOf(next - 1));
            fail = true;
        } else if (ThreadLocalRandom.current().nextInt(100) < Integer.parseInt(s.get("failureRate"))) {
            fail = true;
        }
        if (!fail) return sim.handle(interfaceCode, requestBody);
        if ("TIMEOUT".equals(s.get("failMode"))) {
            // 对方已处理、应答丢失：最难处理的情况，用来检验业务的查询/冲正逻辑
            sim.handle(interfaceCode, requestBody);
            throw new TimeoutException();
        }
        return sim.errorResponse(requestBody, "SIM_FAULT", "模拟故障 / simulated fault");
    }

    private static void sleep(int ms) {
        if (ms <= 0) return;
        try { Thread.sleep(Math.min(ms, 30000)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
