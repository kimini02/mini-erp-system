package com.minierp.backend.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.minierp.backend.domain.demo.service.DemoCleanupService;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import java.util.List;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** 시연 모드 테스트의 공통 준비: 실제 Redis, 시연 켜기, 운영 쪽 사용자 이름 구분. */
@TestPropertySource(properties = { "workflow.demo.enabled=true", "app.mail.enabled=true",
        "app.mail.from=noreply@example.test" })
public abstract class DemoTestSupport extends BoardTestSupport {
    @Container
    protected static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine")
            .withExposedPorts(6379);
    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired
    protected StringRedisTemplate redis;
    @Autowired
    protected DemoCleanupService cleanup;
    protected static final List<String> OPS_NAMES = List.of("운영사원김", "운영팀장이", "운영대표박", "운영외부최");
    @BeforeEach
    void demoFixture() {
        // 이전 테스트가 남긴 시연 공간과 Redis 카운터를 비운다(운영 쪽 행은 건드리지 않는다).
        for (Long id : jdbc.queryForList("SELECT id FROM demo_sessions", Long.class)) {
            cleanup.delete(id);
        }
        redis.execute((org.springframework.data.redis.core.RedisCallback<Object>) connection -> {
            connection.serverCommands().flushAll();
            return null;
        });
        // 시연 쪽 이름과 겹치지 않는 운영 사원 이름. 응답 본문에 이 이름이 나오면 새어 나온 것이다.
        jdbc.update("UPDATE users SET user_name=? WHERE id=?", OPS_NAMES.get(0), employee.getId());
        jdbc.update("UPDATE users SET user_name=? WHERE id=?", OPS_NAMES.get(1), leader.getId());
        jdbc.update("UPDATE users SET user_name=? WHERE id=?", OPS_NAMES.get(2), chief.getId());
        jdbc.update("UPDATE users SET user_name=? WHERE id=?", OPS_NAMES.get(3), outsider.getId());
        // 운영과 같은 결재선 규칙: 부서장 → 상위 부서장, 인사 담당 참조
        jdbc.update("DELETE FROM approval_form_steps");
        jdbc.update("""
            INSERT INTO approval_form_steps(form_id,step_order,line_kind,approver_type) VALUES
            (1,1,'APPROVER','DEPT_HEAD'),(1,2,'APPROVER','UPPER_DEPT_HEAD'),(2,1,'APPROVER','DEPT_HEAD'),
            (3,1,'APPROVER','DEPT_HEAD'),(3,2,'APPROVER','UPPER_DEPT_HEAD'),(4,1,'APPROVER','DEPT_HEAD')
            """);
        jdbc.update("DELETE FROM user_roles WHERE role_id IN (SELECT id FROM roles WHERE code='HR')");
        jdbc.update("DELETE FROM roles WHERE code='HR'");
        jdbc.update("INSERT INTO roles(code,name,is_system) VALUES('HR','인사 담당',0)");
        long hr = jdbc.queryForObject("SELECT id FROM roles WHERE code='HR'", Long.class);
        jdbc.update("INSERT INTO user_roles(user_id,role_id) VALUES(?,?)", outsider.getId(), hr);
        jdbc.update("INSERT INTO approval_form_steps(form_id,step_order,line_kind,approver_type,role_id) VALUES(1,3,'REFERENCE','ROLE',?)", hr);
    }

    protected ResultActions send(HttpMethod method, String url, String token, Object body, String ip) throws Exception {
        MockHttpServletRequestBuilder builder = request(method, url);
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (ip != null) {
            builder.with(servletRequest -> {
                servletRequest.setRemoteAddr(ip);
                return servletRequest;
            });
        }
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        }
        return mvc.perform(builder);
    }

    protected ResultActions send(HttpMethod method, String url, String token, Object body) throws Exception {
        return send(method, url, token, body, null);
    }

    protected ResultActions start(String ip) throws Exception {
        return send(HttpMethod.POST, "/api/v1/demo/start", null, null, ip);
    }

    /** 시연을 시작해 응답 data를 돌려준다. */
    protected JsonNode startOk(String ip) throws Exception {
        return data(start(ip));
    }

    protected JsonNode body(ResultActions action) throws Exception {
        return mapper.readTree(action.andReturn().getResponse().getContentAsString());
    }

    protected long sessionOf(String userName, long sessionId) {
        return jdbc.queryForObject("SELECT id FROM users WHERE demo_session_id=? AND user_name=?", Long.class, sessionId,
                userName);
    }

    protected long sessionIdOf(JsonNode started) {
        return jdbc.queryForObject("SELECT demo_session_id FROM users WHERE id=?", Long.class,
                started.path("user").path("id").asLong());
    }
}
