package com.his.opd;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 门诊定时任务：预约爽约。 */
@Slf4j
@Component
public class OpdJobs {
    private final RegistrationService reg;

    public OpdJobs(RegistrationService reg) { this.reg = reg; }

    @Scheduled(initialDelay = 90_000, fixedDelay = 300_000)
    public void noShows() {
        try {
            int n = reg.markNoShows();
            if (n > 0) log.info("预约爽约 {} 人", n);
        } catch (RuntimeException e) {
            log.warn("爽约处理失败：{}", e.getMessage());
        }
    }
}
