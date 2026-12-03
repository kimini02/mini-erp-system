package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.minierp.backend.domain.assistant.dto.ChatRequest;
import com.minierp.backend.domain.assistant.service.AssistantService;
import com.minierp.backend.global.permission.PermissionAccess;
import com.minierp.backend.global.response.ApiResponse;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 가설: "AI 응답을 기다리는 동안 DB 연결을 쥐고 있다(open-in-view 기본 켜짐 + 커넥션 풀 10개)".
 * 실제 서버(Tomcat) 위에서 동시 질문 4개를 보내고, 가짜 모델이 응답을 붙잡는 동안 HikariCP의 사용 중 연결 수를 잰다.
 * 대조군: 같은 서비스를 트랜잭션으로 감싸 부르는 시험용 엔드포인트(연결 붙잡기를 일부러 재현). 측정이 붙잡기를 실제로 감지하는지 확인한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(AssistantConnectionHoldTest.ControlEndpoint.class)
class AssistantConnectionHoldTest extends AssistantTestSupport {
    private static final int WAITING = 4;

    @TestConfiguration(proxyBeanMethods = false)
    static class ControlEndpoint {
        @RestController
        static class HoldingController {
            private final AssistantService service;
            private final PermissionAccess access;
            private final PlatformTransactionManager tm;
            private final Clock clock;

            HoldingController(AssistantService service, PermissionAccess access, PlatformTransactionManager tm, Clock clock) {
                this.service = service;
                this.access = access;
                this.tm = tm;
                this.clock = clock;
            }

            /**
             * '고치기 전' 경로: 같은 서비스를 부르지만 /api/v1/assistant/** 가 아니라서 open-in-view가 그대로 적용된다.
             * (/api/v1/** 아래라 권한 인터셉터의 사용자 조회(JPA)도 똑같이 일어난다.)
             */
            @PostMapping("/api/v1/test-assistant/chat")
            ApiResponse<Object> chatWithOpenInView(@RequestBody ChatRequest request) {
                return ApiResponse.success(clock, service.chat(access.actor(), request).response());
            }

            /** 일부러 잘못 만든 경로: 서비스 호출 전체를 하나의 트랜잭션으로 감싼다(AI를 기다리는 동안 연결을 쥔다). */
            @PostMapping("/api/v1/test-assistant/chat-in-tx")
            ApiResponse<Object> chatInTransaction(@RequestBody ChatRequest request) {
                return ApiResponse.success(clock, new TransactionTemplate(tm).execute(status -> service.chat(access.actor(), request).response()));
            }
        }
    }

    @LocalServerPort
    int port;
    @Autowired
    Environment env;

    private record Measure(int maxActive, int maxTotal, int poolSize, long normalApiMs, int statusOk) {
    }

    @Test
    void waitingForTheModelHoldsNoDatabaseConnection_whileTheUnfixedPathAndATransactionControlDo() throws Exception {
        String osivSetting = env.getProperty("spring.jpa.open-in-view", "(미설정=기본 true)");
        boolean osivOn = !"false".equals(env.getProperty("spring.jpa.open-in-view"));
        Measure fixed = measure("/api/v1/assistant/chat");
        Measure before = measure("/api/v1/test-assistant/chat");
        Measure control = measure("/api/v1/test-assistant/chat-in-tx");
        String report = """
            [DB 연결 측정] spring.jpa.open-in-view=%s, 커넥션 풀 최대 %d개, 동시 대기 질문 %d개 (가짜 모델이 응답을 붙잡는 동안 HikariCP 사용 중 연결 수)
              ① 고친 뒤(/api/v1/assistant/chat, 이 경로만 open-in-view 제외): 사용 중 최대 %d개, 같은 시각 일반 화면 API %dms, 성공 %d/%d
              ② 고치기 전 상태(같은 서비스, open-in-view 적용 경로):        사용 중 최대 %d개, 같은 시각 일반 화면 API %dms, 성공 %d/%d
              ③ 대조군(서비스 전체를 트랜잭션으로 감싼 경로):              사용 중 최대 %d개, 같은 시각 일반 화면 API %dms, 성공 %d/%d
            """.formatted(osivSetting, fixed.poolSize, WAITING, fixed.maxActive, fixed.normalApiMs, fixed.statusOk, WAITING,
                before.maxActive, before.normalApiMs, before.statusOk, WAITING, control.maxActive, control.normalApiMs,
                control.statusOk, WAITING);
        System.out.println(report);
        Path out = Path.of("target", "assistant-eval", "connection-measure-osiv-" + (osivOn ? "on" : "off") + ".txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report, StandardCharsets.UTF_8);
        assertThat(fixed.statusOk).isEqualTo(WAITING);
        assertThat(before.statusOk).isEqualTo(WAITING);
        assertThat(control.statusOk).isEqualTo(WAITING);
        // ① 응답을 기다리는 동안 DB 연결을 하나도 쥐고 있지 않다(open-in-view 켜짐·꺼짐 모두).
        assertThat(fixed.maxActive).isZero();
        // ② open-in-view가 켜져 있으면 같은 서비스도 기다리는 질문 수만큼 연결을 쥔다. 꺼져 있으면 쥐지 않는다 → 원인은 open-in-view다.
        assertThat(before.maxActive).isEqualTo(osivOn ? WAITING : 0);
        // ③ 측정이 붙잡기를 감지한다는 증거.
        assertThat(control.maxActive).isEqualTo(WAITING);
    }

    private Measure measure(String path) throws Exception {
        HikariDataSource hikari = (HikariDataSource) dataSource;
        HikariPoolMXBean pool = hikari.getHikariPoolMXBean();
        CountDownLatch entered = new CountDownLatch(WAITING);
        CountDownLatch release = new CountDownLatch(1);
        model.reset();
        FakeModel.Step blocking = (params, timeout) -> {
            entered.countDown();
            release.await(30, TimeUnit.SECONDS);
            return Msgs.answer("CLARIFY", "NONE", "무엇을요?");
        };
        for (int i = 0; i < WAITING; i++) {
            model.thenDo(blocking);
        }
        redis.execute((org.springframework.data.redis.core.RedisCallback<Object>) c -> {
            c.serverCommands().flushAll();
            return null;
        });
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        List<CompletableFuture<HttpResponse<String>>> calls = new ArrayList<>();
        for (String name : List.of("김하늘", "박서준", "이수진", "한대표")) {
            calls.add(http.sendAsync(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("Authorization", "Bearer " + token(userId(name))).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"question\":\"그거 언제야?\"}")).build(), HttpResponse.BodyHandlers.ofString()));
        }
        assertThat(entered.await(20, TimeUnit.SECONDS)).as("가짜 모델이 4개 모두 붙잡고 있어야 한다").isTrue();
        Thread.sleep(300);
        int maxActive = 0;
        int maxTotal = 0;
        long normalApiMs = 0;
        for (int i = 0; i < 10; i++) {
            maxActive = Math.max(maxActive, pool.getActiveConnections());
            maxTotal = Math.max(maxTotal, pool.getTotalConnections());
            if (i == 5) {
                // 같은 시각에 일반 화면 API가 정상으로 응답하는지(연결을 기다리지 않는지)
                long started = System.nanoTime();
                var response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/leave/balance"))
                        .header("Authorization", "Bearer " + token(userId("김하늘"))).GET().build(), HttpResponse.BodyHandlers.ofString());
                normalApiMs = (System.nanoTime() - started) / 1_000_000;
                assertThat(response.statusCode()).isEqualTo(200);
            }
            Thread.sleep(50);
        }
        release.countDown();
        int ok = 0;
        for (var call : calls) {
            if (call.get(30, TimeUnit.SECONDS).statusCode() == 200) {
                ok++;
            }
        }
        return new Measure(maxActive, maxTotal, hikari.getMaximumPoolSize(), normalApiMs, ok);
    }
}
