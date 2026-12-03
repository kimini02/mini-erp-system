package com.minierp.backend.domain.assistant.tool;

import com.fasterxml.jackson.databind.JsonNode;

/** 읽기 전용 조회 도구. 쓰기 도구는 만들지 않는다. 호출 전 권한 검사는 ToolRegistry가 한다. */
public interface AssistantTool {
    ToolDefinition definition();

    /** 질문한 사람은 SecurityContext의 로그인 정보다(입력으로 받지 않는다). */
    ToolData run(JsonNode input);
}
