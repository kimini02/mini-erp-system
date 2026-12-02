package com.minierp.backend.domain.demo.controller;

import com.minierp.backend.domain.demo.dto.DemoSessionResponseDto;
import com.minierp.backend.domain.demo.dto.DemoStatusResponseDto;
import com.minierp.backend.domain.demo.service.DemoSpaceService;
import com.minierp.backend.global.permission.PermissionAccess;
import com.minierp.backend.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import java.time.Clock;

/** 로그인 화면의 "시연 해보기". workflow.demo.enabled=true일 때만 만들어지고, 꺼져 있으면 이 경로는 404다. */
@RestController
@RequestMapping("/api/v1/demo")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "workflow.demo.enabled", havingValue = "true")
public class DemoController {
    public record Switch(@NotBlank String role) {
    }

    private final DemoSpaceService service;
    private final PermissionAccess permissions;
    private final Clock clock;
    /** 로그인 화면이 "시연 해보기" 버튼을 보일지 묻는다. 기능이 꺼져 있으면 이 경로 자체가 404라 버튼이 숨는다. */
    @GetMapping("/available")
    public ApiResponse<java.util.Map<String, Object>> available() {
        return ApiResponse.success(clock, java.util.Map.of("enabled", true));
    }

    @PostMapping("/start")
    public ApiResponse<DemoSessionResponseDto> start(HttpServletRequest request) {
        return ApiResponse.success(clock, service.start(request.getRemoteAddr()));
    }

    @PostMapping("/switch")
    public ApiResponse<DemoSessionResponseDto> switchRole(@Valid @RequestBody Switch request) {
        return ApiResponse.success(clock, service.switchRole(permissions.actor(), request.role()));
    }

    @PostMapping("/end")
    public ApiResponse<Void> end() {
        service.end(permissions.actor());
        return ApiResponse.success(clock, null);
    }

    @GetMapping("/status")
    public ApiResponse<DemoStatusResponseDto> status() {
        return ApiResponse.success(clock, service.status(permissions.actor()));
    }
}
