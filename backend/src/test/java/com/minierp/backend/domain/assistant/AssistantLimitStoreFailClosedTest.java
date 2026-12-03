package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.minierp.backend.assistanteval.EvalDay;
import com.minierp.backend.domain.assistant.service.AssistantLimitStore;
import com.minierp.backend.global.exception.BusinessException;
import com.minierp.backend.global.exception.ErrorCode;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/** Redis를 읽거나 쓸 수 없으면 한도를 확인할 수 없으므로 질문을 받지 않는다(실패 시 닫힘, 503). Docker 없이 도는 단위 시험. */
class AssistantLimitStoreFailClosedTest {
    private final Clock clock = Clock.fixed(EvalDay.NOW, EvalDay.ZONE);

    private static void unavailable(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ASSISTANT_UNAVAILABLE);
            assertThat(e.getStatus().value()).isEqualTo(503);
            assertThat(e.getMessage()).contains("AI 비서를 잠시 쓸 수 없어요");
        });
    }

    @Test
    void connectionFailureOnTheConcurrencySlotRejectsTheQuestion() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class, invocation -> {
            throw new RedisConnectionFailureException("Redis down");
        });
        unavailable(() -> new AssistantLimitStore(redis, new AssistantProperties(), clock).acquireSlot(103));
    }

    @Test
    void connectionFailureOnTheDailyCounterRejectsTheQuestion() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class, invocation -> {
            throw new RedisConnectionFailureException("Redis down");
        });
        unavailable(() -> new AssistantLimitStore(redis, new AssistantProperties(), clock).countToday(103));
    }

    @Test
    void anEmptyAnswerFromRedisIsTreatedAsFailureNotAsPermission() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class); // execute()는 null을 돌려준다
        unavailable(() -> new AssistantLimitStore(redis, new AssistantProperties(), clock).acquireSlot(103));
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(values.increment(org.mockito.ArgumentMatchers.anyString())).thenReturn(null);
        when(redis.opsForValue()).thenReturn(values);
        unavailable(() -> new AssistantLimitStore(redis, new AssistantProperties(), clock).countToday(103));
    }

    @Test
    void anUnexpectedRuntimeErrorAlsoClosesTheGate() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class, invocation -> {
            throw new IllegalStateException("LettuceConnectionFactory was destroyed");
        });
        unavailable(() -> new AssistantLimitStore(redis, new AssistantProperties(), clock).acquireSlot(103));
        unavailable(() -> new AssistantLimitStore(redis, new AssistantProperties(), clock).countToday(103));
    }
}
