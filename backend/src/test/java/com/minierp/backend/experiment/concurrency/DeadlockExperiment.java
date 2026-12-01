package com.minierp.backend.experiment.concurrency;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.minierp.backend.global.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.slf4j.LoggerFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 교착 재현. 변형 V1(현재 잠금 순서)과 R1(승인만 문서 → 사용자 순서)에서 같은 요청을 보낸다.
 * F1(approver_id 외래 키를 단독 인덱스로)은 V1과 같은 시나리오를 보낸다.
 * natural은 시작 장벽만, forced는 요청마다 첫 행 잠금 직후 300ms 멈춰 겹치게 한다.
 */
@Testcontainers
@EnabledIfSystemProperty(named = "concurrency.experiment", matches = "true")
class DeadlockExperiment extends ConcurrencyExperimentSupport {
    @Container
    static final MariaDBContainer<?> DATABASE = container();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("spring.datasource.driver-class-name", DATABASE::getDriverClassName);
    }

    private record Target(long document, boolean leave) {
    }

    private record Prepared(List<Call> calls, Map<String, Target> targets, boolean oneWinner) {
    }

    private interface Scenario {
        Prepared prepare();
    }

    @Test
    void measure() throws Exception {
        String variant = System.getProperty("concurrency.variant", "");
        assertThat(variant).isIn("V1", "R1", "F1");
        assertForeignKeyIndex(DATABASE, variant);
        int trials = Integer.getInteger("concurrency.trials", 10);
        Map<String, Scenario> scenarios = new LinkedHashMap<>();
        scenarios.put("D1-approve-vs-withdraw", this::approvalAgainstWithdrawal);
        if (!variant.equals("R1")) {
            scenarios.put("C1-cross-approve", this::crossApproval);
            scenarios.put("C2-cross-submit", this::crossSubmission);
        }
        var logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        var errors = new ListAppender<ILoggingEvent>();
        errors.start();
        logger.addAppender(errors);
        var observed = new ArrayList<Timeline.Event>();
        try (var output = new ExperimentOutput("deadlock", variant, databaseSettings(DATABASE))) {
            for (var scenario : scenarios.entrySet()) {
                for (String mode : List.of("natural", "forced")) {
                    String name = scenario.getKey() + ":" + mode;
                    boolean captured = false;
                    for (int trial = 1; trial <= trials; trial++) {
                        organization();
                        var prepared = scenario.getValue().prepare();
                        var before = new LinkedHashMap<Long, DocumentSnapshot>();
                        prepared.targets().values().forEach(target ->
                                before.put(target.document(), DocumentSnapshot.read(jdbc, target.document())));
                        errors.list.clear();
                        Race race;
                        Timeline.pauseAfterFirstLockMillis = mode.equals("forced") ? 300 : 0;
                        try {
                            race = race(prepared.calls());
                        } finally {
                            Timeline.pauseAfterFirstLockMillis = 0;
                        }
                        observed.addAll(race.events());
                        output.events(name, trial, race.zero(), race.events());
                        var row = new LinkedHashMap<String, Object>();
                        row.put("scenario", scenario.getKey());
                        row.put("mode", mode);
                        row.put("trial", trial);
                        row.put("requests", summarize(race));
                        row.put("exceptions", errors.list.stream().map(DeadlockExperiment::chain).toList());
                        row.putAll(verify(prepared, race, before));
                        output.trial(row);
                        if (!captured && race.events().stream()
                                .anyMatch(event -> Integer.valueOf(1213).equals(event.errorCode))) {
                            captured = true;
                            Files.writeString(output.directory.resolve("deadlocks.txt"),
                                    "### " + name + " trial " + trial + "\n" + latestDeadlock() + "\n\n",
                                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                        }
                    }
                }
            }
        } finally {
            logger.detachAppender(errors);
        }
        // R1 패치 확인: 승인 요청의 첫 행 잠금이 문서여야 한다.
        var firstLock = observed.stream()
                .filter(event -> event.step.equals("user_lock") || event.step.equals("document_lock"))
                .filter(event -> event.request.equals("approve"))
                .map(event -> event.step).findFirst().orElseThrow();
        assertThat(firstLock).isEqualTo(variant.equals("R1") ? "document_lock" : "user_lock");
    }

    static String chain(ILoggingEvent event) {
        var result = new StringBuilder();
        for (var cause = event.getThrowableProxy(); cause != null; cause = cause.getCause()) {
            result.append(result.length() == 0 ? "" : " <- ").append(cause.getClassName());
        }
        return result.toString();
    }

    private Map<String, Object> verify(Prepared prepared, Race race, Map<Long, DocumentSnapshot> before) {
        var violations = new ArrayList<String>();
        var states = new ArrayList<Map<String, Object>>();
        var rolledBack = new LinkedHashMap<String, Boolean>();
        before.forEach((id, snapshot) -> {
            var state = DocumentSnapshot.read(jdbc, id);
            var target = prepared.targets().values().stream().filter(item -> item.document() == id).findFirst()
                    .orElseThrow();
            violations.addAll(state.inconsistencies(target.leave()));
            states.add(state.summary());
        });
        for (var reply : race.replies()) {
            if (reply.status() != 200 && !prepared.oneWinner()) {
                long id = prepared.targets().get(reply.label()).document();
                boolean unchanged = DocumentSnapshot.read(jdbc, id).equals(before.get(id));
                rolledBack.put(reply.label(), unchanged);
                if (!unchanged) {
                    violations.add("실패한 요청의 문서가 처리 전과 다름: " + reply.label());
                }
            }
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("violations", violations);
        result.put("failedRequestDocumentUnchanged", rolledBack);
        result.put("documents", states);
        return result;
    }

    private Prepared approvalAgainstWithdrawal() {
        var drafter = drafter(10);
        long id = draftLeave(drafter, 0, 1);
        submit(drafter, id);
        var target = new Target(id, true);
        return new Prepared(List.of(new Call("approve", "approve", path(id, "approve"), leader),
                new Call("withdraw", "withdraw", path(id, "withdraw"), drafter)),
                Map.of("approve", target, "withdraw", target), true);
    }

    /** A가 올린 문서를 B가, B가 올린 문서를 A가 동시에 승인한다. */
    private Prepared crossApproval() {
        var a = drafter(0);
        var b = drafter(0);
        long ofA = draftGeneral(a, b);
        long ofB = draftGeneral(b, a);
        submit(a, ofA);
        submit(b, ofB);
        return new Prepared(List.of(new Call("approve", "approve", path(ofA, "approve"), b),
                new Call("approve2", "approve", path(ofB, "approve"), a)),
                Map.of("approve", new Target(ofA, false), "approve2", new Target(ofB, false)), false);
    }

    /** A는 B를 결재자로, B는 A를 결재자로 지정한 문서를 동시에 상신한다. */
    private Prepared crossSubmission() {
        var a = drafter(0);
        var b = drafter(0);
        long ofA = draftGeneral(a, b);
        long ofB = draftGeneral(b, a);
        return new Prepared(List.of(new Call("submitA", "submit", path(ofA, "submit"), a),
                new Call("submitB", "submit", path(ofB, "submit"), b)),
                Map.of("submitA", new Target(ofA, false), "submitB", new Target(ofB, false)), false);
    }

    private String latestDeadlock() throws Exception {
        try (var connection = DriverManager.getConnection(DATABASE.getJdbcUrl(), "root", DATABASE.getPassword());
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SHOW ENGINE INNODB STATUS")) {
            assertThat(rows.next()).isTrue();
            String status = rows.getString("Status");
            int start = status.indexOf("LATEST DETECTED DEADLOCK");
            int end = status.indexOf("\nTRANSACTIONS\n", Math.max(start, 0));
            return start < 0 ? "(기록 없음)" : status.substring(start, end < 0 ? status.length() : end);
        }
    }
}
