package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;

/** 켜짐 확인: 켜져 있으면 로그인 사용자에게 200 {enabled:true}, 로그인하지 않으면 401. 꺼진 경우(404)는 AssistantDisabledTest. */
class AssistantAvailableTest extends AssistantTestSupport {
    @Test
    void signedInUsersSeeThatTheAssistantIsOn() throws Exception {
        var response = mvc.perform(get("/api/v1/assistant/available").header("Authorization", "Bearer " + token(userId("김하늘"))))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(JSON.readTree(response.getContentAsString()).path("data").path("enabled").asBoolean()).isTrue();
        assertThat(model.requests).isEmpty();
        assertThat(mvc.perform(get("/api/v1/assistant/available")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }
}
