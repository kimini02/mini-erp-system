package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.minierp.backend.domain.assistant.gateway.ModelCallException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Claude 호출의 시간 제한·재시도 경계. 질문 전체 3초, 호출당 1초, 재시도 최대 5회, 대기 0.1초, 재시도 최소 남은 시간 0.5초로 줄여 확인한다.
 * (운영 기본값: 전체 30초, 호출당 20초, 재시도 1회, 대기 0.5초, 최소 3초)
 */
@TestPropertySource(properties = { "workflow.ai.timeout=3s", "workflow.ai.request-timeout=1s", "workflow.ai.max-retries=5",
        "workflow.ai.retry-backoff=100ms", "workflow.ai.min-attempt-time=500ms" })
class AssistantUpstreamTest extends AssistantTestSupport {
    private static ModelCallException failure(ModelCallException.Kind kind, int status) {
        return new ModelCallException(kind, status, "test " + kind, null);
    }

    @Test
    void retriesRetryableFailuresThenSucceeds() throws Exception {
        model.thenThrow(failure(ModelCallException.Kind.RATE_LIMITED, 429))
                .thenThrow(failure(ModelCallException.Kind.OVERLOADED, 529))
                .thenThrow(failure(ModelCallException.Kind.SERVER_ERROR, 500))
                .thenThrow(failure(ModelCallException.Kind.TIMEOUT, 0))
                .then(Msgs.answer("CLARIFY", "NONE", "무엇을요?"));
        Reply reply = chat(userId("김하늘"), "그거 언제야?");
        assertThat(reply.status()).isEqualTo(200);
        assertThat(model.requests).hasSize(5);
        // 성공한 호출만 반복 수·토큰에 센다.
        assertThat(jdbc.queryForObject("SELECT iterations FROM assistant_requests", Map.of(), Integer.class)).isEqualTo(1);
    }

    @Test
    void stopsAfterTheConfiguredRetriesAndTellsTheUserToTryAgainLater() throws Exception {
        for (int i = 0; i < 6; i++) {
            model.thenThrow(failure(ModelCallException.Kind.RATE_LIMITED, 429));
        }
        Reply reply = chat(userId("김하늘"), "내 연차 알려줘");
        assertThat(reply.status()).isEqualTo(503);
        assertThat(reply.body().path("error").path("code").asText()).isEqualTo("ASSISTANT_UNAVAILABLE");
        assertThat(reply.body().path("error").path("message").asText()).contains("잠시 쓸 수 없어요").contains("잠시 뒤에 다시");
        assertThat(model.requests).hasSize(6);
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM assistant_requests", Map.of());
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("error_code")).isEqualTo("UPSTREAM_RATE_LIMITED");
        assertThat(row.get("iterations")).isEqualTo(0);
    }

    @Test
    void doesNotRetryWhenRetryingCannotHelp() throws Exception {
        model.thenThrow(failure(ModelCallException.Kind.REQUEST_ERROR, 401));
        Reply reply = chat(userId("김하늘"), "내 연차 알려줘");
        assertThat(reply.status()).isEqualTo(503);
        assertThat(model.requests).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT error_code FROM assistant_requests", Map.of(), String.class)).isEqualTo("UPSTREAM_REQUEST_ERROR");
        // 그 밖의 예상하지 못한 예외도 503이고 오류 코드를 남긴다.
        model.thenThrow(new IllegalStateException("boom"));
        assertThat(chat(userId("김하늘"), "다시").status()).isEqualTo(503);
        assertThat(jdbc.queryForList("SELECT error_code FROM assistant_requests ORDER BY id", Map.of(), String.class))
                .containsExactly("UPSTREAM_REQUEST_ERROR", "UPSTREAM_ERROR");
    }

    @Test
    void retriesNeverPushTheWholeQuestionPastTheOverallLimit() throws Exception {
        // 모든 시도가 받은 제한 시간만큼 멈췄다가 시간 초과로 끝나는 최악의 경우.
        FakeModel.Step hang = (params, timeout) -> {
            Thread.sleep(timeout.toMillis());
            throw failure(ModelCallException.Kind.TIMEOUT, 0);
        };
        for (int i = 0; i < 6; i++) {
            model.thenDo(hang);
        }
        long started = System.nanoTime();
        Reply reply = chat(userId("김하늘"), "내 연차 알려줘");
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        assertThat(reply.status()).isEqualTo(503);
        assertThat(jdbc.queryForObject("SELECT error_code FROM assistant_requests", Map.of(), String.class)).isEqualTo("UPSTREAM_TIMEOUT");
        // 전체 3초 + 약간의 처리 시간. 재시도 5회를 다 쓰지 못하고, 마지막 시도는 남은 시간으로 줄어든다.
        assertThat(elapsedMs).isLessThan(3_700);
        assertThat(model.timeouts).hasSizeBetween(2, 4);
        assertThat(model.timeouts.get(0)).isEqualTo(Duration.ofSeconds(1));
        long total = model.timeouts.stream().mapToLong(Duration::toMillis).sum();
        assertThat(total).isLessThanOrEqualTo(3_000);
        for (int i = 1; i < model.timeouts.size(); i++) {
            assertThat(model.timeouts.get(i)).isLessThanOrEqualTo(Duration.ofSeconds(1));
        }
    }

    @Test
    void overallTimeBetweenModelCallsEndsAsATimeoutFailureNotAnUpstreamError() throws Exception {
        // 모델 호출은 성공하지만 오래 걸려 전체 3초가 지난 경우: 다음 호출을 하지 않고 TIMEOUT으로 끝낸다.
        model.thenDo((params, timeout) -> {
            Thread.sleep(3_200);
            return Msgs.tools(Msgs.toolUse("toolu_1", "get_my_leave_balance", "{}"));
        });
        Reply reply = chat(userId("김하늘"), "내 연차 알려줘");
        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.data().path("status").asText()).isEqualTo("FAILED");
        assertThat(reply.data().path("answer").asText()).contains("시간이 너무 오래");
        assertThat(model.requests).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT error_code FROM assistant_requests", Map.of(), String.class)).isEqualTo("TIMEOUT");
    }
}
