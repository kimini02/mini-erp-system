package com.minierp.backend.domain.assistant.dto;

import java.util.List;

/** history는 최근 몇 턴만 쓰며, 클라이언트가 보낸 값이라 믿지 않는다(권한 판단에 쓰지 않는다). */
public record ChatRequest(String question, List<HistoryTurn> history) {
}
