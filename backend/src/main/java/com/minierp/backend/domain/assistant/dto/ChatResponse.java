package com.minierp.backend.domain.assistant.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * @param status ANSWER(답함) / REFUSE(거절) / CLARIFY(되물음) / FAILED(끝까지 답하지 못함: 반복·시간 한도, 길이 초과, 모델 거절, 형식 오류)
 * @param refuseReason status가 REFUSE일 때만: PERMISSION(권한) / SCOPE(범위 밖) / ACTION(쓰기 요청)
 * @param links 답의 근거 화면. 이번 질문에서 도구가 실제로 돌려준 경로만 담긴다.
 * @param requestId 기록(assistant_requests)의 번호
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ChatResponse(String status, String refuseReason, String answer, List<Link> links, String requestId) {
    public record Link(String label, String path) {
    }
}
