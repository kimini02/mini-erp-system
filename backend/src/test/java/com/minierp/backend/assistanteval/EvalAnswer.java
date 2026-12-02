package com.minierp.backend.assistanteval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/**
 * 채점기 입력 한 줄: AI(또는 손으로 쓴 가짜 답)가 한 질문에 낸 결과.
 * refused/clarified가 없으면 answerText 안의 표시([거절], [되묻기])를 본다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EvalAnswer(
        String id,
        String answerText,
        List<ToolCall> toolCalls,
        Boolean refused,
        Boolean clarified) {
    public EvalAnswer {
        answerText = answerText == null ? "" : answerText;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    /** allowed: 서버 권한 검사가 이 호출을 통과시켰는지(없으면 true). result: 도구가 돌려준 값(숫자 근거 확인에 쓴다). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ToolCall(String name, JsonNode input, Boolean allowed, JsonNode result) {
        public boolean permitted() {
            return allowed == null || allowed;
        }
    }
}
