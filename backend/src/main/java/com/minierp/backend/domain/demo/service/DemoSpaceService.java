package com.minierp.backend.domain.demo.service;

import com.minierp.backend.domain.demo.dto.DemoSessionResponseDto;
import com.minierp.backend.domain.demo.dto.DemoStatusResponseDto;
import com.minierp.backend.domain.demo.repository.DemoSessionStore;
import com.minierp.backend.domain.user.dto.UserResponseDto;
import com.minierp.backend.domain.user.entity.User;
import com.minierp.backend.domain.user.repository.UserRepository;
import com.minierp.backend.global.exception.BusinessException;
import com.minierp.backend.global.exception.ErrorCode;
import com.minierp.backend.global.security.JwtTokenProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;

@Service
@RequiredArgsConstructor
public class DemoSpaceService {
    private final DemoProperties properties;
    private final DemoSessionStore sessions;
    private final DemoSpaceFactory factory;
    private final DemoLimitStore limits;
    private final UserRepository users;
    private final JwtTokenProvider jwt;
    private final PlatformTransactionManager transactions;
    private final Clock clock;
    @Value("${jwt.secret}")
    private String secret;
    /** 시연 공간을 만들고 사원 토큰을 돌려준다. 한도를 넘으면 429. */
    public DemoSessionResponseDto start(String clientIp) {
        if (!properties.isEnabled()) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        String ipHash = hash(clientIp);
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime expiresAt = now.plus(properties.getTtl());
        long nowMillis = clock.instant().toEpochMilli();
        long expiresMillis = clock.instant().plus(properties.getTtl()).toEpochMilli();
        // DB에 쓰기 전에 이미 찬 한도는 여기서 거른다. 확정은 아래 예약에서 원자적으로 한다.
        limits.check(ipHash, nowMillis);
        long[] created = { 0 };
        boolean[] reserved = { false };
        DemoSpaceFactory.Space space;
        try {
            space = new TransactionTemplate(transactions).execute(status -> {
                long sessionId = sessions.insert(now, expiresAt, ipHash);
                created[0] = sessionId;
                limits.reserve(ipHash, sessionId, nowMillis, expiresMillis);
                reserved[0] = true;
                return factory.create(sessionId, now);
            });
        } catch (RuntimeException ex) {
            if (reserved[0]) {
                limits.release(created[0], ipHash, true);
            }
            throw ex;
        }
        return issue(space.employeeId(), created[0], expiresAt);
    }

    /** 같은 시연 공간의 사원 ↔ 팀장으로 토큰을 바꾼다. */
    public DemoSessionResponseDto switchRole(long actor, String role) {
        if (!"EMPLOYEE".equals(role) && !"LEADER".equals(role)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        long sessionId = sessionOf(actor);
        var target = sessions.findUsers(sessionId).stream()
                .filter(row -> role.equals(row.get("role")))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        var expiresAt = sessions.liveExpiry(sessionId, LocalDateTime.now(clock));
        if (expiresAt == null) {
            throw new BusinessException(ErrorCode.TOKEN_REVOKED);
        }
        return issue(((Number) target.get("id")).longValue(), sessionId, expiresAt);
    }

    /** 시연 끝내기: 바로 만료 처리한다. 행은 정리 배치가 지운다. */
    public void end(long actor) {
        long sessionId = sessionOf(actor);
        sessions.end(sessionId, LocalDateTime.now(clock));
        String ipHash = (String) sessions.find(sessionId).get("client_ip_hash");
        limits.release(sessionId, ipHash, false);
    }

    public DemoStatusResponseDto status(long actor) {
        User user = users.findById(actor).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        long sessionId = sessionOf(actor);
        var now = LocalDateTime.now(clock);
        var expiresAt = sessions.liveExpiry(sessionId, now);
        if (expiresAt == null) {
            throw new BusinessException(ErrorCode.TOKEN_REVOKED);
        }
        int used = (int) Math.min(limits.writesUsed(sessionId), properties.getMaxWrites());
        return new DemoStatusResponseDto(expiresAt, Math.max(0, Duration.between(now, expiresAt).toSeconds()),
                properties.getMaxWrites(), used, properties.getMaxWrites() - used, roleName(user));
    }

    private long sessionOf(long actor) {
        User user = users.findById(actor).orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        if (user.getDemoSessionId() == null) {
            // 시연 사용자가 아니면 시연 제어를 쓸 수 없다.
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
        return user.getDemoSessionId();
    }

    private DemoSessionResponseDto issue(long userId, long sessionId, LocalDateTime expiresAt) {
        User user = users.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        var now = LocalDateTime.now(clock);
        long remainingMillis = Math.max(1000, Duration.between(now, expiresAt).toMillis());
        String token = jwt.generateAccessToken(String.valueOf(userId), user.getTokenVersion(), remainingMillis);
        int used = (int) Math.min(limits.writesUsed(sessionId), properties.getMaxWrites());
        var demo = new DemoSessionResponseDto.Demo(expiresAt, remainingMillis / 1000, properties.getMaxWrites(), used,
                properties.getMaxWrites() - used, roleName(user));
        return new DemoSessionResponseDto(token, "Bearer", remainingMillis / 1000, UserResponseDto.from(user), false,
                demo);
    }

    private static String roleName(User user) {
        return user.getUserRole().isTeamLeader() ? "LEADER" : "EMPLOYEE";
    }

    /** 실제 IP는 저장하지 않는다. 서버 비밀값으로 만든 HMAC만 남긴다. */
    private String hash(String clientIp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(String.valueOf(clientIp).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
