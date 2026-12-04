package com.minierp.backend.domain.assistant;

import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** AI 비서 설정(workflow.ai.*). 모델·effort·한도는 코드 수정 없이 바꿀 수 있다. API 키는 여기에 없다(환경 변수만). */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "workflow.ai")
public class AssistantProperties {
    private boolean enabled = false;
    /** anthropic(실제 Claude API) 또는 fake(정해 둔 답을 만드는 가짜 모델, local·test 프로필 전용 — AssistantProviderGuard). */
    private String provider = "anthropic";
    /** 3단계 측정에서 Haiku 5.5·Opus 5.5와 바꿔 비교한다. */
    private String model = "claude-sonnet-5-5";
    /** low, medium, high, xhigh, max. 이 모델은 thinking을 끌 수 없어 effort로 생각 양을 줄인다. */
    private String effort = "low";
    private int maxTokens = 4096;
    /** 모델 호출 반복 최대 횟수 */
    private int maxIterations = 5;
    /** 한 질문에서 실행할 수 있는 도구 호출 총 횟수 */
    private int maxToolCalls = 5;
    /** 한 질문의 전체 제한 시간(모델 호출 + 재시도 + 도구 실행). 재시도까지 포함해도 넘지 않는다. */
    private Duration timeout = Duration.ofSeconds(30);
    /** Claude 호출 한 번(시도 하나)의 제한 시간. SDK 기본값(10분)을 쓰지 않는다. 남은 전체 시간이 더 짧으면 그 값을 쓴다. */
    private Duration requestTimeout = Duration.ofSeconds(20);
    /** 429·529·5xx·시간 초과·연결 오류일 때 다시 시도하는 횟수(SDK 자동 재시도는 끄고 서버가 직접 센다). */
    private int maxRetries = 1;
    private Duration retryBackoff = Duration.ofMillis(500);
    /** 재시도를 시작하려면 대기 뒤에도 남아 있어야 하는 최소 시간. 이보다 적으면 재시도하지 않고 멈춘다. */
    private Duration minAttemptTime = Duration.ofSeconds(3);
    /**
     * 한도 확인용 Redis 연결의 명령·연결 제한 시간. Redis가 멈췄을 때 Lettuce 기본값(60초)만큼 사용자를 붙잡지 않고 빨리 거절하려는 것이다.
     * 전역 spring.data.redis.timeout은 건드리지 않고 AI 비서 한도 저장소 전용 연결에만 쓴다.
     */
    private Duration redisTimeout = Duration.ofSeconds(1);
    /** 목록형 도구(결재 대기·휴가자·공휴일)가 한 번에 돌려주는 최대 행 수. 넘으면 truncated와 전체 건수를 알린다. */
    private int listRowLimit = 20;
    private int maxQuestionLength = 300;
    /** 서버에 저장하지 않는 대화 기록 중 모델에 보낼 최근 메시지 수 */
    private int historyMessages = 6;
    private int maxHistoryMessageLength = 1000;
    /** 1인 하루 질문 수(한국 시간 기준 날짜) */
    private int dailyLimit = 30;
    /** 서버 전체에서 동시에 처리하는 질문 수 */
    private int maxConcurrent = 4;
}
