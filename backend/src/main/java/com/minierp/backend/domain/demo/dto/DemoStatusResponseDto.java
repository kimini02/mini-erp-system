package com.minierp.backend.domain.demo.dto;

import java.time.LocalDateTime;

public record DemoStatusResponseDto(
        LocalDateTime expiresAt,
        long remainingSeconds,
        int writeLimit,
        int writesUsed,
        int writesRemaining,
        String role) {
}
