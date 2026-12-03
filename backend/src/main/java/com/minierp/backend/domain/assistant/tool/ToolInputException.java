package com.minierp.backend.domain.assistant.tool;

/** 모델이 넣은 도구 입력이 올바르지 않을 때. 모델에 오류 결과로 돌려준다. */
public class ToolInputException extends RuntimeException {
    public ToolInputException(String message) {
        super(message);
    }
}
