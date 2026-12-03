package com.minierp.backend.domain.assistant.service;

import com.minierp.backend.domain.assistant.AssistantEnabled;
import com.minierp.backend.domain.assistant.AssistantProperties;
import com.minierp.backend.global.exception.BusinessException;
import com.minierp.backend.global.exception.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * 남용·비용 폭주를 막는 한도 두 가지를 Redis로 센다.
 * - 동시 처리 N개(서버 전체): 만료 시각을 점수로 둔 정렬 집합. 프로세스가 죽어 반납을 못 해도 시간이 지나면 스스로 빠진다.
 * - 1인 하루 질문 수(한국 시간 기준 날짜): 하루짜리 카운터.
 * Redis를 읽거나 쓸 수 없으면 한도를 확인할 수 없으므로 질문을 받지 않는다(실패 시 닫힘, 503).
 */
@Slf4j
@AssistantEnabled
@Component
public class AssistantLimitStore implements DisposableBean {
    private static final String INFLIGHT = "assistant:inflight";
    private static final String DAILY = "assistant:daily:";
    // 확인과 예약이 한 번에 일어나야 동시에 들어와도 한도를 넘지 않는다.
    private static final DefaultRedisScript<Long> RESERVE = new DefaultRedisScript<>("""
        redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
        if redis.call('ZCARD', KEYS[1]) >= tonumber(ARGV[2]) then return 0 end
        redis.call('ZADD', KEYS[1], ARGV[3], ARGV[4])
        return 1
        """, Long.class);
    private final StringRedisTemplate redis;
    private final AssistantProperties properties;
    private final Clock clock;
    private final LettuceConnectionFactory ownFactory;

    /**
     * 운영 생성자: 앱 공용 Redis 설정(host·port·password)을 읽되, 이 저장소 전용 연결을 따로 만든다.
     * Lettuce 기본값은 명령 제한 60초에 끊김 중 명령 대기라서, Redis가 멈추면 질문이 60초 동안 붙잡힌다.
     * 여기서는 제한 시간을 짧게 두고 끊겨 있으면 명령을 바로 거절해, 실패 시 닫힘이 빨리 일어나게 한다.
     * (연결 팩토리를 빈으로 올리지 않는다: 다른 기능이 쓰는 기본 Redis 연결을 대체하지 않으려는 것이다.)
     */
    @Autowired
    public AssistantLimitStore(RedisProperties redisProperties, AssistantProperties properties, Clock clock) {
        RedisStandaloneConfiguration standalone = new RedisStandaloneConfiguration(redisProperties.getHost(), redisProperties.getPort());
        standalone.setDatabase(redisProperties.getDatabase());
        if (redisProperties.getPassword() != null) {
            standalone.setPassword(redisProperties.getPassword());
        }
        Duration timeout = properties.getRedisTimeout();
        LettuceClientConfiguration client = LettuceClientConfiguration.builder().commandTimeout(timeout)
                .clientOptions(ClientOptions.builder().socketOptions(SocketOptions.builder().connectTimeout(timeout).build())
                        .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS).build())
                .build();
        this.ownFactory = new LettuceConnectionFactory(standalone, client);
        this.ownFactory.afterPropertiesSet();
        this.redis = new StringRedisTemplate(ownFactory);
        this.properties = properties;
        this.clock = clock;
    }

    /** 테스트용: 준비된 템플릿(모의 객체 등)을 그대로 쓴다. */
    public AssistantLimitStore(StringRedisTemplate redis, AssistantProperties properties, Clock clock) {
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
        this.ownFactory = null;
    }

    @Override
    public void destroy() {
        if (ownFactory != null) {
            ownFactory.destroy();
        }
    }

    /** 동시 처리 자리를 하나 잡는다. 찼으면 429. 돌려받은 토큰으로 release한다. */
    public String acquireSlot(long userId) {
        String token = UUID.randomUUID().toString();
        long now = clock.millis();
        long expires = now + properties.getTimeout().toMillis() + Duration.ofSeconds(15).toMillis();
        try {
            Long reserved = redis.execute(RESERVE, List.of(INFLIGHT), Long.toString(now),
                    Integer.toString(properties.getMaxConcurrent()), Long.toString(expires), token);
            if (reserved == null) {
                throw new IllegalStateException("Redis가 한도 확인 결과를 돌려주지 않았습니다.");
            }
            if (reserved != 1L) {
                logLimited(userId, "CONCURRENT_LIMIT");
                throw new BusinessException(ErrorCode.ASSISTANT_BUSY);
            }
            return token;
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            // 실패 시 닫힘: 한도를 확인할 수 없으면 질문을 받지 않는다(한도 없이 통과시키면 비용이 무제한으로 나갈 수 있다).
            log.warn("AI 비서 한도 확인 실패(Redis): 요청을 거절합니다.", e);
            throw new BusinessException(ErrorCode.ASSISTANT_UNAVAILABLE);
        }
    }

    /**
     * 한도에 걸린 요청은 DB에 저장하지 않는 대신 남용 감시용 로그 한 줄을 남긴다: 사용자 ID, 한도 종류, 시각(질문 내용은 남기지 않는다).
     */
    private void logLimited(long userId, String kind) {
        log.warn("assistant-limit userId={} kind={} at={}", userId, kind, LocalDateTime.now(clock));
    }

    public void release(String token) {
        try {
            redis.opsForZSet().remove(INFLIGHT, token);
        } catch (RuntimeException e) {
            // 자리는 만료 시각이 지나면 스스로 빠진다.
            log.warn("AI 비서 동시 처리 자리 반납 실패(만료로 정리됨)", e);
        }
    }

    /** 오늘 질문 수를 하나 센다. 한도를 넘으면 되돌리고 429. */
    public void countToday(long userId) {
        String key = DAILY + userId + ":" + LocalDate.now(clock);
        try {
            Long count = redis.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redis.expire(key, Duration.ofHours(48));
            }
            if (count == null) {
                throw new IllegalStateException("Redis가 일일 질문 수를 돌려주지 않았습니다.");
            }
            if (count > properties.getDailyLimit()) {
                redis.opsForValue().decrement(key);
                logLimited(userId, "DAILY_LIMIT");
                throw new BusinessException(ErrorCode.ASSISTANT_DAILY_LIMIT);
            }
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("AI 비서 일일 한도 확인 실패(Redis): 요청을 거절합니다.", e);
            throw new BusinessException(ErrorCode.ASSISTANT_UNAVAILABLE);
        }
    }
}
