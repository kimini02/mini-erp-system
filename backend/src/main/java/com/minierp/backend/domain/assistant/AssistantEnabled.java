package com.minierp.backend.domain.assistant;

import java.lang.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * AI 비서 기능 스위치. workflow.ai.enabled=true일 때만 이 표시가 붙은 빈이 만들어진다(기본 꺼짐).
 * 꺼져 있으면 컨트롤러도, Claude 클라이언트도 없다 → /api/v1/assistant/** 는 404.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnProperty(name = "workflow.ai.enabled", havingValue = "true")
public @interface AssistantEnabled {
}
