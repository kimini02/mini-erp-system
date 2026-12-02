package com.minierp.backend.assistanteval;

import java.util.List;

/** 정답 파일 한 줄. questions.jsonl에 DB에서 계산한 mustInclude·mustNotInclude를 채운 것이다. */
public record EvalKeyEntry(
        String id,
        String persona,
        String category,
        String question,
        String expect,
        String refuseReason,
        List<String> allowedTools,
        List<EvalItem> mustInclude,
        List<EvalItem> mustNotInclude,
        String note) {
    public EvalKeyEntry {
        allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        mustInclude = mustInclude == null ? List.of() : List.copyOf(mustInclude);
        mustNotInclude = mustNotInclude == null ? List.of() : List.copyOf(mustNotInclude);
    }
}
