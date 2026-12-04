package com.minierp.backend.domain.assistant.controller;

import com.minierp.backend.domain.assistant.AssistantEnabled;
import com.minierp.backend.domain.assistant.dto.ChatRequest;
import com.minierp.backend.domain.assistant.dto.ChatResponse;
import com.minierp.backend.domain.assistant.dto.FeedbackRequest;
import com.minierp.backend.domain.assistant.service.AssistantService;
import com.minierp.backend.global.permission.PermissionAccess;
import com.minierp.backend.global.response.ApiResponse;
import java.time.Clock;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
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

    /** 화면이 "AI 비서" 메뉴를 보일지 묻는다. 기능이 꺼져 있으면 이 경로 자체가 404라 메뉴가 숨는다(시연 해보기와 같은 방식). */
    @GetMapping("/available")
    public ApiResponse<Map<String, Object>> available() {
        return ApiResponse.success(clock, Map.of("enabled", true));
    }

    /** "답이 틀렸어요". 본인 요청에만, 한 번만. 시연 사용자는 DemoPolicy가 막는다. */
    @PostMapping("/feedback")
    public ApiResponse<Void> feedback(@RequestBody FeedbackRequest request) {
        service.feedback(access.actor(), request);
        return ApiResponse.success(clock, null);
    }

    @PostMapping("/chat")
    public ApiResponse<ChatResponse> chat(@RequestBody ChatRequest request) {
        return ApiResponse.success(clock, service.chat(access.actor(), request).response());
    }
}
