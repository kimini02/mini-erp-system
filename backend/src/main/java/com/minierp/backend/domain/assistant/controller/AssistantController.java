package com.minierp.backend.domain.assistant.controller;

import com.minierp.backend.domain.assistant.AssistantEnabled;
import com.minierp.backend.domain.assistant.dto.ChatRequest;
import com.minierp.backend.domain.assistant.dto.ChatResponse;
import com.minierp.backend.domain.assistant.service.AssistantService;
import com.minierp.backend.global.permission.PermissionAccess;
import com.minierp.backend.global.response.ApiResponse;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 비서 조회 채팅. 로그인한 사용자 전원이 쓰며 메뉴 권한은 따로 없다(도구마다 필요한 권한을 서버가 검사한다).
 * 시연 사용자는 DemoPolicy가 POST를 막는다. workflow.ai.enabled=false(기본)면 이 컨트롤러가 없어 404다.
 */
@AssistantEnabled
@RestController
@RequestMapping("/api/v1/assistant")
@RequiredArgsConstructor
public class AssistantController {
    private final AssistantService service;
    private final PermissionAccess access;
    private final Clock clock;

    @PostMapping("/chat")
    public ApiResponse<ChatResponse> chat(@RequestBody ChatRequest request) {
        return ApiResponse.success(clock, service.chat(access.actor(), request).response());
    }
}
