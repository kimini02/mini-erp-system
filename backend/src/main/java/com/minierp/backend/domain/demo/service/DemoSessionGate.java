package com.minierp.backend.domain.demo.service;

import com.minierp.backend.domain.demo.repository.DemoSessionStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.time.Clock;
import java.time.LocalDateTime;

/** 시연 사용자의 토큰이 지금도 쓸 수 있는지 판단한다. 설정이 꺼졌거나, 끝냈거나, 만료됐으면 쓸 수 없다. */
@Component
@RequiredArgsConstructor
public class DemoSessionGate {
    private final DemoProperties properties;
    private final DemoSessionStore sessions;
    private final Clock clock;
    public boolean isLive(long sessionId) {
        return properties.isEnabled() && sessions.liveExpiry(sessionId, LocalDateTime.now(clock)) != null;
    }
}
