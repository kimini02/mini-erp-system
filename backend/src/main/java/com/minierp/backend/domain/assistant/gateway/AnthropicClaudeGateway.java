package com.minierp.backend.domain.assistant.gateway;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.RequestOptions;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.minierp.backend.domain.assistant.AssistantEnabled;
import com.minierp.backend.domain.assistant.AssistantProperties;
import java.net.SocketTimeoutException;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 공식 Java SDK(com.anthropic:anthropic-java)로 Claude를 부른다.
 * - 키는 환경 변수 ANTHROPIC_API_KEY에서만 읽고(fromEnv), 클라이언트는 처음 부를 때 만든다. 키가 없어도 서버는 뜨고 질문은 503으로 끝난다.
 * - SDK 기본값(요청당 10분, 자동 재시도 2회)을 쓰지 않는다: 재시도는 끄고(서버가 남은 시간으로 직접 센다), 기본 제한 시간도 workflow.ai.request-timeout으로 낮춘다.
 * - SDK 예외는 ModelCallException(재시도 가능 여부·오류 코드)으로 바꿔 던진다.
 */
@Slf4j
@AssistantEnabled
@ConditionalOnProperty(name = "workflow.ai.provider", havingValue = "anthropic", matchIfMissing = true)
@Component
public class AnthropicClaudeGateway implements ClaudeGateway {
    private final AssistantProperties properties;
    private final String testBaseUrl;
    private final String testApiKey;
    private volatile AnthropicClient client;

    @Autowired
    public AnthropicClaudeGateway(AssistantProperties properties) {
        this(properties, null, null);
        if (System.getenv("ANTHROPIC_API_KEY") == null || System.getenv("ANTHROPIC_API_KEY").isBlank()) {
            log.warn("workflow.ai.enabled=true 이지만 환경 변수 ANTHROPIC_API_KEY가 없습니다. AI 비서 질문은 실패합니다.");
        }
    }

    /** 테스트 전용: 로컬 가짜 HTTP 서버로 SDK 설정(재시도 끔, 제한 시간)과 오류 변환을 확인한다. 운영 코드는 쓰지 않는다. */
    AnthropicClaudeGateway(AssistantProperties properties, String baseUrl, String apiKey) {
        this.properties = properties;
        this.testBaseUrl = baseUrl;
        this.testApiKey = apiKey;
    }

    @Override
    public Message create(MessageCreateParams params, Duration timeout) {
        try {
            return client().messages().create(params, RequestOptions.builder().timeout(timeout).build());
        } catch (AnthropicServiceException e) {
            int status = e.statusCode();
            ModelCallException.Kind kind = status == 429 ? ModelCallException.Kind.RATE_LIMITED
                    : status == 529 ? ModelCallException.Kind.OVERLOADED
                    : status >= 500 ? ModelCallException.Kind.SERVER_ERROR : ModelCallException.Kind.REQUEST_ERROR;
            throw new ModelCallException(kind, status, "Claude 응답 " + status, e);
        } catch (AnthropicIoException e) {
            boolean timedOut = hasCause(e, SocketTimeoutException.class);
            throw new ModelCallException(timedOut ? ModelCallException.Kind.TIMEOUT : ModelCallException.Kind.CONNECTION, 0,
                    timedOut ? "Claude 호출 시간 초과" : "Claude 연결 오류", e);
        } catch (ModelCallException e) {
            throw e;
        } catch (RuntimeException e) {
            // 키 없음 등 설정 오류와 SDK 내부 오류: 다시 해도 같다.
            throw new ModelCallException(ModelCallException.Kind.REQUEST_ERROR, 0, "Claude 호출 실패: " + e.getClass().getSimpleName(), e);
        }
    }

    private static boolean hasCause(Throwable error, Class<? extends Throwable> type) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (type.isInstance(current) || (current.getMessage() != null && current.getMessage().toLowerCase().contains("timeout"))) {
                return true;
            }
        }
        return false;
    }

    private AnthropicClient client() {
        AnthropicClient local = client;
        if (local == null) {
            synchronized (this) {
                if (client == null) {
                    var builder = testBaseUrl == null ? AnthropicOkHttpClient.builder().fromEnv()
                            : AnthropicOkHttpClient.builder().baseUrl(testBaseUrl).apiKey(testApiKey);
                    client = builder.maxRetries(0).timeout(properties.getRequestTimeout()).build();
                }
                local = client;
            }
        }
        return local;
    }
}
