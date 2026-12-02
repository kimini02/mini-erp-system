package com.minierp.backend.domain.demo.service;

import com.minierp.backend.domain.demo.repository.DemoSessionStore;
import com.minierp.backend.global.exception.BusinessException;
import com.minierp.backend.global.exception.ErrorCode;
import com.minierp.backend.global.security.DemoRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import java.util.Map;

/** 시연 사용자의 요청을 컨트롤러에 닿기 전에 허용 목록으로 걸러 낸다. 운영 사용자의 요청은 그대로 지난다. */
@Component
@RequiredArgsConstructor
public class DemoGuardInterceptor implements HandlerInterceptor {
    private final DemoPolicy policy;
    private final DemoProperties properties;
    private final DemoLimitStore limits;
    private final DemoSessionStore sessions;
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Long sessionId = DemoRequest.sessionId();
        if (sessionId == null) {
            return true;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        var decision = policy.decide(request.getMethod(), path);
        if (decision.kind() == DemoPolicy.Kind.BLOCKED) {
            throw new BusinessException(ErrorCode.DEMO_BLOCKED, Map.of("reasonCode", decision.reason().name(),
                    "reason", decision.reason().text()));
        }
        if (decision.kind() == DemoPolicy.Kind.COUNTED) {
            long used = limits.countWrite(sessionId);
            if (used > properties.getMaxWrites()) {
                throw new BusinessException(ErrorCode.DEMO_WRITE_LIMIT,
                        Map.of("limit", properties.getMaxWrites()));
            }
            sessions.updateWriteCount(sessionId, (int) used);
        }
        return true;
    }
}
