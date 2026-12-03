package com.minierp.backend.domain.assistant.tool;

import java.util.List;

/** 도구 실행 결과: 모델에 돌려줄 정해 둔 칸(data), 행 수, 근거 화면. */
public record ToolData(Object data, int rows, List<ToolSource> sources) {
}
