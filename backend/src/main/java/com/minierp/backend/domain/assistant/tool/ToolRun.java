package com.minierp.backend.domain.assistant.tool;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/**
 * 도구 호출 한 번의 결과.
 *
 * @param allowed 권한 검사를 통과했는가(없는 도구·권한 없음이면 false)
 * @param error 모델에 오류(is_error)로 돌려주는가
 * @param content 모델에 돌려줄 tool_result 본문(JSON 문자열, 데이터로 감싸져 있다)
 * @param data 평가 기록용: 도구가 돌려준 칸 그대로(오류면 null)
 */
public record ToolRun(
        String tool,
        String inputJson,
        boolean allowed,
        boolean error,
        String errorCode,
        Integer rows,
        long latencyMs,
        String content,
        JsonNode data,
        List<ToolSource> sources) {
}
