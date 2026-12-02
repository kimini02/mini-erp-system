package com.minierp.backend.domain.demo.dto;

import com.minierp.backend.domain.user.dto.UserResponseDto;
import java.time.LocalDateTime;

/** 로그인 응답(accessToken, user 등)과 같은 모양에 시연 정보(demo)를 더한다. */
public record DemoSessionResponseDto(
        String accessToken,
        String tokenType,
        long expiresIn,
        UserResponseDto user,
        boolean mustChangePassword,
        Demo demo) {
    public record Demo(
            LocalDateTime expiresAt,
            long remainingSeconds,
            int writeLimit,
            int writesUsed,
            int writesRemaining,
            String role) {
    }
}
