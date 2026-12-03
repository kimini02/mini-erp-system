package com.minierp.backend.domain.assistant.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.anthropic.models.messages.MessageCreateParams;
import com.minierp.backend.domain.assistant.AssistantProperties;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 실제 SDK 게이트웨이를 로컬 가짜 HTTP 서버에 붙여 확인한다(실제 Claude API는 부르지 않는다).
 * SDK 기본값(자동 재시도 2회, 요청당 10분)이 꺼져 있는지, 상태 코드·시간 초과가 ModelCallException으로 바뀌는지 본다.
 */
class AnthropicClaudeGatewayTest {
    private HttpServer server;
    private final AtomicInteger hits = new AtomicInteger();
    private volatile int status = 200;
    private volatile long sleepMillis = 0;
    private AnthropicClaudeGateway gateway;
    private final MessageCreateParams params = MessageCreateParams.builder().model("claude-sonnet-5-5").maxTokens(16L).addUserMessage("hi").build();

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            hits.incrementAndGet();
            try {
                Thread.sleep(sleepMillis);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            String body = status == 200
                    ? "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-sonnet-5-5\",\"content\":[{\"type\":\"text\",\"text\":\"ok\"}],\"stop_reason\":\"end_turn\",\"stop_sequence\":null,\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}"
                    : "{\"type\":\"error\",\"error\":{\"type\":\"api_error\",\"message\":\"test\"}}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("content-type", "application/json");
            try {
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (java.io.IOException ignored) {
                // 클라이언트가 먼저 끊은 경우(시간 초과)
            } finally {
                exchange.close();
            }
        });
        server.start();
        gateway = new AnthropicClaudeGateway(new AssistantProperties(), "http://127.0.0.1:" + server.getAddress().getPort(), "test-key-not-real");
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void successReturnsTheMessage() {
        assertThat(gateway.create(params, Duration.ofSeconds(5)).content()).hasSize(1);
        assertThat(hits).hasValue(1);
    }

    @Test
    void errorStatusesBecomeModelCallExceptionsAndTheSdkNeverRetriesOnItsOwn() {
        record Case(int status, ModelCallException.Kind kind, boolean retryable) {
        }
        for (Case test : new Case[] { new Case(429, ModelCallException.Kind.RATE_LIMITED, true),
                new Case(529, ModelCallException.Kind.OVERLOADED, true), new Case(500, ModelCallException.Kind.SERVER_ERROR, true),
                new Case(503, ModelCallException.Kind.SERVER_ERROR, true), new Case(400, ModelCallException.Kind.REQUEST_ERROR, false),
                new Case(401, ModelCallException.Kind.REQUEST_ERROR, false) }) {
            status = test.status;
            hits.set(0);
            assertThatThrownBy(() -> gateway.create(params, Duration.ofSeconds(5))).isInstanceOfSatisfying(ModelCallException.class, e -> {
                assertThat(e.kind()).as("status " + test.status).isEqualTo(test.kind);
                assertThat(e.retryable()).isEqualTo(test.retryable);
                assertThat(e.status()).isEqualTo(test.status);
            });
            // SDK 기본값이라면 429·5xx에서 2번 더 시도했을 것이다. 서버가 남은 시간으로 직접 센다.
            assertThat(hits).as("status " + test.status).hasValue(1);
        }
    }

    @Test
    void aSlowServerEndsAtTheGivenTimeoutNotAtTheSdkDefault() {
        sleepMillis = 3_000;
        long started = System.nanoTime();
        assertThatThrownBy(() -> gateway.create(params, Duration.ofMillis(400))).isInstanceOfSatisfying(ModelCallException.class, e -> {
            assertThat(e.kind()).isEqualTo(ModelCallException.Kind.TIMEOUT);
            assertThat(e.retryable()).isTrue();
            assertThat(e.errorCode()).isEqualTo("UPSTREAM_TIMEOUT");
        });
        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(2_000);
        assertThat(hits).hasValue(1);
    }

    @Test
    void connectionRefusedIsRetryableAndDoesNotHang() {
        server.stop(0);
        assertThatThrownBy(() -> gateway.create(params, Duration.ofSeconds(2))).isInstanceOfSatisfying(ModelCallException.class,
                e -> assertThat(e.kind()).isIn(ModelCallException.Kind.CONNECTION, ModelCallException.Kind.TIMEOUT));
    }

    @Test
    void settingsHaveShortDefaultsInsteadOfTheSdkOnes() {
        var properties = new AssistantProperties();
        assertThat(properties.getTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.getRequestTimeout()).isLessThan(Duration.ofMinutes(10)).isEqualTo(Duration.ofSeconds(20));
        assertThat(properties.getMaxRetries()).isEqualTo(1);
        assertThat(properties.getListRowLimit()).isEqualTo(20);
    }
}
