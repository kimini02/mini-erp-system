package com.minierp.backend.domain.assistant.service;

/** assistant_requests 한 행(답 원문은 없다). */
public record AssistantRecord(
        long userId,
        String question,
        String status,
        String refuseReason,
        String model,
        String effort,
        int iterations,
        long inputTokens,
        long outputTokens,
        long cacheReadTokens,
        long cacheWriteTokens,
        long latencyMs,
        String errorCode) {
}
