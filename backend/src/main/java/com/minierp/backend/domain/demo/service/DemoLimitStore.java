package com.minierp.backend.domain.demo.service;

import com.minierp.backend.global.exception.BusinessException;
import com.minierp.backend.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import java.time.Duration;
import java.util.List;

/** 시연 한도 3종(열린 공간 수, 같은 IP의 시작 횟수, 공간당 쓰기 횟수)을 Redis로 센다. */
@Service
@RequiredArgsConstructor
public class DemoLimitStore {
    private static final String OPEN = "demo:open";
    private static final String IP = "demo:ip:";
    private static final String WRITES = "demo:writes:";
    // 확인과 예약이 한 번에 일어나야 동시에 시작해도 한도를 넘지 않는다.
    // 열린 공간은 만료 시각을 점수로 둔 정렬 집합이라, 정리 배치가 늦어도 만료된 공간은 스스로 빠진다.
    private static final DefaultRedisScript<Long> RESERVE = new DefaultRedisScript<>("""
        redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
        local ip = tonumber(redis.call('GET', KEYS[2]) or '0')
        if ip >= tonumber(ARGV[3]) then return 1 end
        if redis.call('ZCARD', KEYS[1]) >= tonumber(ARGV[2]) then return 2 end
        if ARGV[7] == '1' then
          local n = redis.call('INCR', KEYS[2])
          if n == 1 then redis.call('EXPIRE', KEYS[2], ARGV[4]) end
          redis.call('ZADD', KEYS[1], ARGV[6], ARGV[5])
        end
        return 0
        """, Long.class);
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
        redis.call('ZREM', KEYS[1], ARGV[1])
        redis.call('DEL', KEYS[3])
        if ARGV[2] == '1' then
          local ip = tonumber(redis.call('GET', KEYS[2]) or '0')
          if ip > 0 then redis.call('DECR', KEYS[2]) end
        end
        return 1
        """, Long.class);
    private final StringRedisTemplate redis;
    private final DemoProperties properties;
    /** DB에 쓰기 전에 한도가 이미 찼는지만 본다(예약하지 않는다). */
    public void check(String ipHash, long nowMillis) {
        run(ipHash, nowMillis, "", 0, false);
    }

    /** 한도를 확인하고 자리를 예약한다. 찼으면 429. */
    public void reserve(String ipHash, long sessionId, long nowMillis, long expiresMillis) {
        run(ipHash, nowMillis, Long.toString(sessionId), expiresMillis, true);
    }

    private void run(String ipHash, long nowMillis, String member, long expiresMillis, boolean commit) {
        Long result = redis.execute(RESERVE, List.of(OPEN, IP + ipHash), Long.toString(nowMillis),
                Integer.toString(properties.getMaxOpenSpaces()), Integer.toString(properties.getMaxStartsPerIp()),
                Long.toString(properties.getIpWindow().toSeconds()), member, Long.toString(expiresMillis),
                commit ? "1" : "0");
        if (result != null && result == 1L) {
            throw new BusinessException(ErrorCode.DEMO_IP_LIMIT);
        }
        if (result != null && result == 2L) {
            throw new BusinessException(ErrorCode.DEMO_CAPACITY_FULL);
        }
    }

    /** 공간이 끝났거나 만들다 실패했을 때 자리를 돌려준다. startReserved가 true면 IP 횟수도 되돌린다. */
    public void release(long sessionId, String ipHash, boolean startReserved) {
        redis.execute(RELEASE, List.of(OPEN, IP + ipHash, WRITES + sessionId), Long.toString(sessionId),
                startReserved ? "1" : "0");
    }

    /** 허용된 쓰기 한 번을 센다. 이번 요청까지 포함한 횟수를 돌려준다. */
    public long countWrite(long sessionId) {
        String key = WRITES + sessionId;
        Long count = redis.opsForValue().increment(key);
        if (count != null && count == 1L) {
            redis.expire(key, properties.getTtl().plus(Duration.ofHours(1)));
        }
        return count == null ? Long.MAX_VALUE : count;
    }

    public long writesUsed(long sessionId) {
        String value = redis.opsForValue().get(WRITES + sessionId);
        return value == null ? 0 : Long.parseLong(value);
    }
}
