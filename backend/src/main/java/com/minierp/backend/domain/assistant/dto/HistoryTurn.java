package com.minierp.backend.domain.assistant.dto;

/** 클라이언트가 들고 있는 이전 대화 한 줄(서버에 저장하지 않는다). role은 user 또는 assistant. */
public record HistoryTurn(String role, String content) {
}
