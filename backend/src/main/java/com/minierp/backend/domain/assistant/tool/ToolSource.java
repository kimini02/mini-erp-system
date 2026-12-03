package com.minierp.backend.domain.assistant.tool;

/** 답의 근거가 되는 화면 경로(프론트 라우트)와 표시 이름. 모델이 지어내지 못하도록 도구 결과에만 담긴다. */
public record ToolSource(String path, String label) {
}
