package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.minierp.backend.domain.demo.service.DemoPolicy;
import org.junit.jupiter.api.Test;

/** 시연 사용자는 AI 비서를 쓸 수 없다(허용 목록에 없는 POST는 막힌다). 시연에서 쓸지는 4단계에서 정한다. */
class AssistantDemoPolicyTest {
    @Test
    void demoUsersAreBlockedFromTheAssistantChat() {
        var decision = new DemoPolicy().decide("POST", "/api/v1/assistant/chat");
        assertThat(decision.kind()).isEqualTo(DemoPolicy.Kind.BLOCKED);
        assertThat(decision.reason()).isEqualTo(DemoPolicy.Reason.SCOPE);
    }

    @Test
    void demoUsersCannotSendFeedbackEither() {
        assertThat(new DemoPolicy().decide("POST", "/api/v1/assistant/feedback").kind()).isEqualTo(DemoPolicy.Kind.BLOCKED);
    }
}
