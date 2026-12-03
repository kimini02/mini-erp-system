package com.minierp.backend.domain.assistant.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** 모델이 구조화 출력(output_config.format)으로 내는 최종 답. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record FinalAnswer(String status, String refuseReason, String answer, List<String> sources) {
}
