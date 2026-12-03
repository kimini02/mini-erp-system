package com.minierp.backend.domain.assistant.dto;

/** "답이 틀렸어요". 자유 입력 칸은 일부러 없다(답 원문·개인정보가 기록에 쌓이지 않게). reason은 FeedbackReason의 이름. */
public record FeedbackRequest(String requestId, String reason) {
}
