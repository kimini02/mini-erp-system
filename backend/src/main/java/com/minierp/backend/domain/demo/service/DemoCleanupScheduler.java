package com.minierp.backend.domain.demo.service;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 10분마다 만료된 시연 공간을 지운다. 시연 기능이 꺼져 있어도 남은 공간은 계속 지운다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.batches.enabled", havingValue = "true", matchIfMissing = true)
public class DemoCleanupScheduler {
    private final DemoCleanupService service;
    @Scheduled(cron = "0 */10 * * * *", zone = "Asia/Seoul")
    public void cleanup() {
        service.runOnce();
    }
}
