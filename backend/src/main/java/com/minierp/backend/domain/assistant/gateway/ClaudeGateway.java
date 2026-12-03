package com.minierp.backend.domain.assistant.gateway;

import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import java.time.Duration;

/**
 * Claude Messages API를 부르는 곳을 하나로 모은 경계. 테스트는 이 인터페이스에 가짜 모델(정해 둔 응답을 순서대로 돌려주는 것)을 끼운다.
 * 실제 API는 AnthropicClaudeGateway만 부른다.
 */
public interface ClaudeGateway {
    /** @param timeout 이 호출에 줄 수 있는 남은 시간 */
    Message create(MessageCreateParams params, Duration timeout);
}
