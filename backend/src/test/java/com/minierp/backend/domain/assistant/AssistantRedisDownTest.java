package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Redis 컨테이너를 실제로 멈추고 질문한다: 한도 없이 통과시키지 않고 503, Claude는 한 번도 부르지 않는다. */
class AssistantRedisDownTest extends AssistantTestSupport {
    @Test
    void whenRedisIsDownTheQuestionIsRefusedAndClaudeIsNeverCalled() throws Exception {
        // 먼저 정상 동작을 확인한 뒤 Redis를 멈춘다.
        model.then(Msgs.answer("CLARIFY", "NONE", "무엇을요?"));
        assertThat(chat(userId("김하늘"), "정상일 때").status()).isEqualTo(200);
        model.reset();
        REDIS.stop();
        long started = System.nanoTime();
        Reply reply = chat(userId("김하늘"), "Redis가 멈춘 뒤");
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        System.out.println("[Redis 장애 시험] 거절까지 걸린 시간 " + elapsedMs + "ms");
        assertThat(reply.status()).isEqualTo(503);
        assertThat(reply.body().path("error").path("code").asText()).isEqualTo("ASSISTANT_UNAVAILABLE");
        assertThat(reply.body().path("error").path("message").asText()).contains("AI 비서를 잠시 쓸 수 없어요");
        assertThat(model.requests).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_requests", Map.of(), Integer.class)).isEqualTo(1);
        // 사용자를 오래 붙잡아 두지 않는다.
        assertThat(elapsedMs).isLessThan(5_000);
    }
}
