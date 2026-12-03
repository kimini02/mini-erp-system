package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

/** 요청 앞부분(도구 + 시스템 + 출력 형식)의 크기를 잰다: 비용 추정의 근거이고, 지시문이 부풀어 오르는 것을 막는 상한이다. */
class AssistantRequestSizeTest extends AssistantTestSupport {
    @Test
    void measuresTheStablePrefixThatPromptCachingCovers() throws Exception {
        model.then(Msgs.answer("CLARIFY", "NONE", "무엇을요?"));
        chat(userId("김하늘"), "그거 언제야?");
        JsonNode body = Msgs.body(model.requests.get(0));
        String tools = body.path("tools").toString();
        String system = body.path("system").toString();
        String format = body.path("output_config").toString();
        String userTurn = body.path("messages").toString();
        String report = "[요청 크기(글자)] tools=%d(한글 %d) system=%d(한글 %d) output_config=%d user=%d(한글 %d)".formatted(
                tools.length(), hangul(tools), system.length(), hangul(system), format.length(), userTurn.length(), hangul(userTurn));
        System.out.println(report);
        java.nio.file.Files.createDirectories(java.nio.file.Path.of("target", "assistant-eval"));
        java.nio.file.Files.writeString(java.nio.file.Path.of("target", "assistant-eval", "request-size.txt"), report);
        // 도구 5개 + 지시문이 6천 글자를 넘지 않는다(캐시 대상이라 커져도 싸지만, 지시문이 길어지면 모델이 놓친다).
        assertThat(tools.length() + system.length() + format.length()).isLessThan(9000);
    }

    private static long hangul(String text) {
        return text.chars().filter(c -> c >= 0xAC00 && c <= 0xD7A3).count();
    }
}
