package com.minierp.backend.experiment.concurrency;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minierp.backend.domain.user.entity.User;
import com.minierp.backend.domain.user.entity.UserRole;
import com.minierp.backend.domain.user.repository.UserRepository;
import com.minierp.backend.global.security.JwtTokenProvider;
import com.minierp.backend.support.FixedClockTestConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.MariaDBContainer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static java.time.temporal.TemporalAdjusters.next;
import static org.assertj.core.api.Assertions.assertThat;

/** 실제 서버 포트로 HTTP 요청을 보내는 동시성 실험의 공통 준비. */
@Import({FixedClockTestConfiguration.class, Timeline.Instrumentation.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("mariadb")
@TestPropertySource(properties = {"app.batches.enabled=false", "INITIAL_ADMIN_LOGIN_ID=", "INITIAL_ADMIN_NAME=",
        "INITIAL_ADMIN_EMAIL=", "INITIAL_ADMIN_PASSWORD="})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class ConcurrencyExperimentSupport {
    @LocalServerPort
    int port;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    UserRepository users;
    @Autowired
    JwtTokenProvider jwt;
    @Autowired
    Clock clock;
    final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    Person leader;
    Person secondLeader;
    Person chief;
    LocalDate monday;

    record Person(long id, String token) {
    }

    /** 동시에 보낼 요청 하나. label은 시간축의 트랜잭션 이름이다. */
    record Call(String label, String action, String path, Person actor) {
    }

    record Reply(String label, String action, int status, String errorCode, String body, double millis) {
    }

    record Race(long zero, List<Reply> replies, List<Timeline.Event> events) {
    }

    static MariaDBContainer<?> container(String... command) {
        var database = new MariaDBContainer<>("mariadb:10.11").withDatabaseName("workflow_test");
        if (command.length > 0) {
            database.withCommand(command);
        }
        return database;
    }

    @BeforeEach
    void organization() {
        leader = person("leader", UserRole.TEAM_LEADER);
        secondLeader = person("leader2", UserRole.TEAM_LEADER);
        chief = person("chief", UserRole.ADMIN);
        jdbc.update("UPDATE users SET department_id=1 WHERE id=?", chief.id());
        head(leader);
        jdbc.update("UPDATE departments SET head_user_id=? WHERE id=1", chief.id());
        jdbc.update(
                "UPDATE approval_forms SET allow_line_edit=(code='GENERAL'),skip_self=1,dedupe_approver=1,fallback_to_upper=1");
        jdbc.update("DELETE FROM approval_form_steps");
        jdbc.update("""
                INSERT INTO approval_form_steps(form_id,step_order,line_kind,approver_type)
                VALUES(1,1,'APPROVER','DEPT_HEAD'),(2,1,'APPROVER','DEPT_HEAD'),(3,1,'APPROVER','DEPT_HEAD')
                """);
        monday = LocalDate.now(clock).with(next(DayOfWeek.MONDAY));
    }

    void head(Person person) {
        jdbc.update("UPDATE departments SET head_user_id=? WHERE id=2", person.id());
    }

    Person person(String name, UserRole role) {
        String login = "exp-" + UUID.randomUUID();
        User user = User.create(name, login, login + "@example.test", "unused-encoded", "01", "사원");
        user.changeRole(role);
        user = users.saveAndFlush(user);
        return new Person(user.getId(), jwt.generateAccessToken(user.getId().toString(), user.getTokenVersion()));
    }

    Person drafter(int annualDays) {
        Person person = person("drafter", UserRole.USER);
        if (annualDays > 0) {
            jdbc.update("""
                    INSERT INTO leave_ledger(user_id,leave_year,entry_type,days,memo,created_at)
                    VALUES(?,?,'GRANT',?,'fixture',?)
                    """, person.id(), monday.getYear(), annualDays, LocalDateTime.now(clock));
        }
        return person;
    }

    private HttpResponse<String> send(Person actor, String path, Object body, String label) {
        try {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(Duration.ofSeconds(40))
                    .header("Authorization", "Bearer " + actor.token())
                    .header("Content-Type", "application/json");
            if (label != null) {
                request.header(Timeline.HEADER, label);
            }
            request.POST(body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** 준비 요청은 시간축에 남기지 않는다. */
    JsonNode setup(Person actor, String path, Object body) {
        var response = send(actor, path, body, null);
        assertThat(response.statusCode()).as(path + " " + response.body()).isBetween(200, 299);
        try {
            return mapper.readTree(response.body()).path("data");
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    long draftLeave(Person drafter, int week, int days) {
        var begin = monday.plusWeeks(week);
        return setup(drafter, "/api/v1/approval-documents", Map.of("formCode", "LEAVE", "title", "동시성 휴가",
                "body", Map.of("leaveType", "ANNUAL", "startDate", begin.toString(),
                        "endDate", begin.plusDays(days - 1L).toString(), "reason", "실험"))).path("id").asLong();
    }

    long draftGeneral(Person drafter, Person manualApprover) {
        var body = new LinkedHashMap<String, Object>();
        body.put("formCode", "GENERAL");
        body.put("title", "동시성 품의");
        body.put("body", Map.of("content", "실험"));
        if (manualApprover != null) {
            body.put("line", List.of(Map.of("userId", manualApprover.id(), "lineKind", "APPROVER")));
        }
        return setup(drafter, "/api/v1/approval-documents", body).path("id").asLong();
    }

    void submit(Person drafter, long document) {
        setup(drafter, path(document, "submit"), null);
    }

    static String path(long document, String action) {
        return "/api/v1/approval-documents/" + document + "/" + action;
    }

    private Reply reply(Call call) {
        long start = System.nanoTime();
        var response = send(call.actor(), call.path(), null, call.label());
        double millis = (System.nanoTime() - start) / 1e6;
        String code = null;
        if (response.statusCode() >= 400) {
            try {
                code = mapper.readTree(response.body()).path("error").path("code").asText(null);
            } catch (Exception ignored) {
                code = "unparsed";
            }
        }
        return new Reply(call.label(), call.action(), response.statusCode(), code,
                response.statusCode() >= 400 ? response.body() : null, millis);
    }

    /** 모든 요청 스레드가 장벽에 모인 뒤 동시에 보낸다. */
    Race race(List<Call> calls) throws Exception {
        Timeline.drain();
        long[] zero = new long[1];
        var gate = new CyclicBarrier(calls.size(), () -> zero[0] = System.nanoTime());
        var pool = Executors.newFixedThreadPool(calls.size());
        try {
            var futures = calls.stream().map(call -> pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                return reply(call);
            })).toList();
            List<Reply> replies = new ArrayList<>();
            for (var future : futures) {
                replies.add(future.get(60, TimeUnit.SECONDS));
            }
            // 응답을 받은 직후에도 필터의 마지막 기록이 남을 수 있어 요청 수만큼 모일 때까지 기다린다.
            List<Timeline.Event> events = new ArrayList<>();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            do {
                events.addAll(Timeline.drain());
                if (events.stream().filter(event -> event.step.equals("response")).count() >= calls.size()) {
                    break;
                }
                Thread.sleep(5);
            } while (System.nanoTime() < deadline);
            events.sort(Comparator.comparingLong(event -> event.nanos));
            assertThat(events.stream().filter(event -> event.step.equals("response")).count())
                    .isEqualTo(calls.size());
            return new Race(zero[0], replies, events);
        } finally {
            pool.shutdownNow();
        }
    }

    /** 요청별 결과와 가장 오래 걸린 잠금 가능 문장. */
    List<Map<String, Object>> summarize(Race race) {
        return race.replies().stream().map(reply -> {
            var mine = race.events().stream().filter(event -> event.request.equals(reply.label())).toList();
            var longest = mine.stream().filter(event -> event.millis != null && Timeline.canWait(event.step))
                    .max(Comparator.comparingDouble(event -> event.millis)).orElse(null);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("tx", reply.label());
            row.put("action", reply.action());
            row.put("status", reply.status());
            row.put("errorCode", reply.errorCode());
            row.put("body", reply.body());
            row.put("millis", reply.millis());
            row.put("longestWaitStep", longest == null ? null : longest.step);
            row.put("longestWaitMillis", longest == null ? null : longest.millis);
            row.put("dbErrors", mine.stream().filter(event -> event.errorCode != null)
                    .map(event -> Map.of("code", event.errorCode, "step", event.step)).toList());
            row.put("committed", mine.stream().anyMatch(event -> event.step.equals("commit") && event.errorCode == null));
            row.put("conditionalLineRows", mine.stream().filter(event -> event.step.equals("line_action_update"))
                    .map(event -> event.rows).toList());
            row.put("versionRows", mine.stream().filter(event -> event.step.equals("document_version_update"))
                    .map(event -> event.rows).toList());
            return row;
        }).toList();
    }

    /**
     * approval_lines.approver_id 외래 키가 쓰는 인덱스. 없는 사용자를 결재자로 넣어 실패시키고 InnoDB 외래 키
     * 오류 기록의 "in child table, in index ..."를 읽는다. 넣으려던 행은 롤백한다.
     */
    String approverForeignKeyIndex(MariaDBContainer<?> database) throws java.sql.SQLException {
        long document = draftGeneral(drafter(0), drafter(0));
        String before = InnoDbMonitor.section(InnoDbMonitor.status(database), "LATEST FOREIGN KEY ERROR");
        try (var connection = InnoDbMonitor.root(database)) {
            connection.setAutoCommit(false);
            try (var insert = connection.prepareStatement("""
                    INSERT INTO approval_lines(document_id,step_order,line_kind,approver_id,approver_name,
                      approver_title,approver_dept,source,status)
                    VALUES(?,99,'APPROVER',?,'probe','probe','probe','MANUAL','WAITING')
                    """)) {
                insert.setLong(1, document);
                insert.setLong(2, Long.MAX_VALUE);
                insert.executeUpdate();
                throw new AssertionError("없는 사용자를 결재자로 넣었는데 외래 키 오류가 나지 않았다");
            } catch (java.sql.SQLException expected) {
                assertThat(expected.getErrorCode()).as(expected.getMessage()).isEqualTo(1452);
            } finally {
                connection.rollback();
            }
        }
        String after = InnoDbMonitor.section(InnoDbMonitor.status(database), "LATEST FOREIGN KEY ERROR");
        assertThat(after).as("외래 키 오류 기록이 새로 남아야 한다").isNotEqualTo(before);
        return InnoDbMonitor.childIndex(after);
    }

    /** F1은 외래 키가 단독 인덱스를, 나머지 변형은 기존 결재함 인덱스를 써야 한다. */
    void assertForeignKeyIndex(MariaDBContainer<?> database, String variant) throws java.sql.SQLException {
        assertThat(approverForeignKeyIndex(database)).as("approver_id 외래 키의 인덱스")
                .isEqualTo(variant.equals("F1") ? "idx_approval_lines_approver" : "idx_approval_lines_turn");
    }

    Map<String, Object> databaseSettings(MariaDBContainer<?> database) {
        var settings = new LinkedHashMap<String, Object>();
        jdbc.query("""
                SHOW GLOBAL VARIABLES WHERE Variable_name IN ('version','tx_isolation','innodb_snapshot_isolation',
                  'innodb_lock_wait_timeout','innodb_rollback_on_timeout','innodb_deadlock_detect','log_bin')
                """, row -> {
            settings.put(row.getString(1), row.getString(2));
        });
        settings.put("imageId", database.getContainerInfo().getImageId());
        return Map.of("database", settings);
    }
}
