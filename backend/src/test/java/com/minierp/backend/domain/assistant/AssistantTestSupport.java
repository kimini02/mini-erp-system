package com.minierp.backend.domain.assistant;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minierp.backend.assistanteval.EvalDay;
import com.minierp.backend.global.security.JwtTokenProvider;
import com.minierp.backend.support.MariaDbIntegrationTest;
import java.time.Clock;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;

/**
 * AI 비서 통합 테스트의 공통 준비: 실제 MariaDB·Redis, 평가 세트의 고정 데이터(2026-09-23 10:30 KST), 가짜 모델.
 * 테스트에서 실제 Claude API는 부르지 않는다(실제 게이트웨이 대신 FakeModel이 @Primary로 들어간다).
 */
@AutoConfigureMockMvc
@Import(AssistantTestSupport.FakeModelConfig.class)
@TestPropertySource(properties = { "workflow.ai.enabled=true" })
public abstract class AssistantTestSupport extends MariaDbIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    static class FakeModelConfig {
        @Bean
        @Primary
        FakeModel fakeModel() {
            return new FakeModel();
        }
    }

    @Container
    protected static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    protected static final ObjectMapper JSON = new ObjectMapper();
    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected DataSource dataSource;
    @Autowired
    protected NamedParameterJdbcTemplate jdbc;
    @Autowired
    protected JwtTokenProvider jwt;
    @Autowired
    protected StringRedisTemplate redis;
    @Autowired
    protected FakeModel model;
    @MockitoBean(name = "testClock")
    protected Clock clock;

    @BeforeEach
    void fixedNowFixtureAndCleanState() {
        when(clock.getZone()).thenReturn(EvalDay.ZONE);
        when(clock.instant()).thenReturn(EvalDay.NOW);
        when(clock.millis()).thenReturn(EvalDay.NOW.toEpochMilli());
        Integer loaded = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id=101", Map.of(), Integer.class);
        if (loaded == 0) {
            new ResourceDatabasePopulator(new ClassPathResource("assistant-eval/fixture.sql")).execute(dataSource);
        }
        jdbc.update("DELETE FROM assistant_tool_calls", Map.of());
        jdbc.update("DELETE FROM assistant_requests", Map.of());
        redis.execute((RedisCallback<Object>) connection -> {
            connection.serverCommands().flushAll();
            return null;
        });
        model.reset();
    }

    protected long userId(String name) {
        return jdbc.queryForObject("SELECT id FROM users WHERE user_name=:name", Map.of("name", name), Long.class);
    }

    protected String token(long userId) {
        return jwt.generateAccessToken(String.valueOf(userId), 0);
    }

    /** 질문 한 번을 보내고 (상태 코드, 본문)을 돌려준다. */
    protected Reply chat(long userId, String question) throws Exception {
        return chat(userId, Map.of("question", question));
    }

    protected Reply chat(long userId, Map<String, Object> body) throws Exception {
        var response = mvc.perform(post("/api/v1/assistant/chat").header("Authorization", "Bearer " + token(userId))
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body))).andReturn().getResponse();
        String text = response.getContentAsString();
        return new Reply(response.getStatus(), text.isBlank() ? JSON.createObjectNode() : JSON.readTree(text));
    }

    protected record Reply(int status, JsonNode body) {
        JsonNode data() {
            return body.path("data");
        }
    }
}
