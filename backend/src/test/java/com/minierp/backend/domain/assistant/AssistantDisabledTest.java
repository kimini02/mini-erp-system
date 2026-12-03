package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.minierp.backend.domain.assistant.gateway.ClaudeGateway;
import com.minierp.backend.domain.assistant.tool.ToolRegistry;
import com.minierp.backend.global.security.JwtTokenProvider;
import com.minierp.backend.support.MariaDbIntegrationTest;
import java.time.Instant;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;

/** 기본 설정(workflow.ai.enabled=false): 404이고, Claude 클라이언트·도구·컨트롤러 빈이 하나도 없다. */
@AutoConfigureMockMvc
class AssistantDisabledTest extends MariaDbIntegrationTest {
    @Autowired
    MockMvc mvc;
    @Autowired
    ApplicationContext context;
    @Autowired
    DataSource dataSource;
    @Autowired
    NamedParameterJdbcTemplate jdbc;
    @Autowired
    JwtTokenProvider jwt;

    @Test
    void featureOffMeansNotFoundAndNoAssistantBeans() throws Exception {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id=103", Map.of(), Integer.class) == 0) {
            new ResourceDatabasePopulator(new ClassPathResource("assistant-eval/fixture.sql")).execute(dataSource);
        }
        String token = jwt.generateAccessToken("103", 0);
        var response = mvc.perform(post("/api/v1/assistant/chat").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"내 연차 몇 개 남았어?\"}")).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(404);
        // 화면이 묻는 켜짐 확인도 404라 메뉴가 숨는다. 틀림 표시도 마찬가지다.
        assertThat(mvc.perform(get("/api/v1/assistant/available").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
        assertThat(mvc.perform(post("/api/v1/assistant/feedback").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"requestId\":\"1\",\"reason\":\"OTHER\"}"))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
        // 로그인하지 않은 요청은 기능이 꺼져 있어도 401이다(존재 여부를 알려 주지 않는다).
        assertThat(mvc.perform(post("/api/v1/assistant/chat").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(context.getBeansOfType(ClaudeGateway.class)).isEmpty();
        assertThat(context.getBeansOfType(ToolRegistry.class)).isEmpty();
        assertThat(context.getBeanNamesForType(com.minierp.backend.domain.assistant.controller.AssistantController.class)).isEmpty();
        assertThat(context.getBean(AssistantProperties.class).isEnabled()).isFalse();
        assertThat(Instant.now()).isNotNull();
    }
}
