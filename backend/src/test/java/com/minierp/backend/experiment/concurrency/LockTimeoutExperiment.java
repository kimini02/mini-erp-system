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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 다른 세션이 행을 잡고 놓지 않을 때의 응답과 롤백 범위. 잠금 대기 시간만 3초로 줄인다. */
@Testcontainers
@EnabledIfSystemProperty(named = "concurrency.experiment", matches = "true")
class LockTimeoutExperiment extends ConcurrencyExperimentSupport {
    @Container
    static final MariaDBContainer<?> DATABASE = container("--innodb-lock-wait-timeout=3");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("spring.datasource.driver-class-name", DATABASE::getDriverClassName);
    }

    private enum Held {
        DRAFTER_ROW, APPROVER_ROW, NEXT_APPROVER_ROW, DOCUMENT_ROW
    }

    private record Case(String name, String action, Held held) {
    }

    @Test
    void measure() throws Exception {
        String variant = System.getProperty("concurrency.variant", "");
        assertThat(variant).isEqualTo("V1");
        int trials = Integer.getInteger("concurrency.timeoutTrials", 3);
        var cases = List.of(
                new Case("T1-approve-drafter-row", "approve", Held.DRAFTER_ROW),
                new Case("T1-submit-drafter-row", "submit", Held.DRAFTER_ROW),
                new Case("T1-withdraw-drafter-row", "withdraw", Held.DRAFTER_ROW),
                new Case("T2-approve-approver-row", "approve", Held.APPROVER_ROW),
                new Case("T3-approve-document-row", "approve", Held.DOCUMENT_ROW),
                // 아래 둘은 몇 가지 쓰기가 끝난 뒤에 대기 초과가 나는 경우다.
                new Case("T4-submit-approver-row", "submit", Held.APPROVER_ROW),
                new Case("T5-approve-next-approver-row", "approve", Held.NEXT_APPROVER_ROW));
        var logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        var errors = new ListAppender<ILoggingEvent>();
        errors.start();
        logger.addAppender(errors);
        try (var output = new ExperimentOutput("timeout", variant, databaseSettings(DATABASE))) {
            for (var item : cases) {
                for (int trial = 1; trial <= trials; trial++) {
                    organization();
                    var drafter = drafter(10);
                    boolean twoSteps = item.held() == Held.NEXT_APPROVER_ROW;
                    long id = twoSteps ? draftTwoSteps(drafter) : draftLeave(drafter, 0, 1);
                    if (!item.action().equals("submit")) {
                        submit(drafter, id);
                    }
                    Person actor = item.action().equals("approve") ? leader : drafter;
                    var call = new Call("A", item.action(), path(id, item.action()), actor);
                    var before = DocumentSnapshot.read(jdbc, id);
                    var sequencesBefore = sequences();
                    errors.list.clear();
                    Race race;
                    boolean unchanged;
                    try (var holder = DATABASE.createConnection("")) {
                        holder.setAutoCommit(false);
                        String table = item.held() == Held.DOCUMENT_ROW ? "approval_documents" : "users";
                        long row = switch (item.held()) {
                            case DRAFTER_ROW -> drafter.id();
                            case APPROVER_ROW -> leader.id();
                            case NEXT_APPROVER_ROW -> secondLeader.id();
                            case DOCUMENT_ROW -> id;
                        };
                        try (var lock = holder.prepareStatement(
                                "SELECT id FROM " + table + " WHERE id=? FOR UPDATE")) {
                            lock.setLong(1, row);
                            assertThat(lock.executeQuery().next()).isTrue();
                        }
                        race = race(List.of(call));
                        unchanged = DocumentSnapshot.read(jdbc, id).equals(before)
                                && sequences().equals(sequencesBefore);
                        holder.rollback();
                    }
                    output.events(item.name(), trial, race.zero(), race.events());
                    var exceptions = errors.list.stream().map(DeadlockExperiment::chain).toList();
                    // 잠금을 푼 뒤 같은 요청이 남은 흔적 없이 처리되는지 확인한다.
                    var retry = race(List.of(call));
                    var after = DocumentSnapshot.read(jdbc, id);
                    var result = new LinkedHashMap<String, Object>();
                    result.put("scenario", item.name());
                    result.put("trial", trial);
                    result.put("requests", summarize(race));
                    result.put("exceptions", exceptions);
                    result.put("writesBeforeFailure", race.events().stream()
                            .filter(event -> event.errorCode == null && event.rows != null && event.rows > 0)
                            .map(event -> event.step + ":" + event.rows).toList());
                    result.put("allRowsUnchanged", unchanged);
                    result.put("before", before.summary());
                    result.put("retryStatus", retry.replies().get(0).status());
                    result.put("violations", twoSteps
                            ? (after.status().equals("IN_PROGRESS")
                                    && after.approverStatuses().equals(List.of("APPROVED", "PENDING"))
                                    && after.historyCount("APPROVE") == 1 ? List.of() : List.of("재시도 결과가 다름"))
                            : after.inconsistencies(true));
                    result.put("afterRetry", Map.of("state", after.summary()));
                    output.trial(result);
                }
            }
        } finally {
            logger.detachAppender(errors);
        }
    }

    private long draftTwoSteps(Person drafter) {
        return setup(drafter, "/api/v1/approval-documents", Map.of("formCode", "GENERAL", "title", "두 단계 품의",
                "body", Map.of("content", "실험"), "line", List.of(
                        Map.of("userId", leader.id(), "lineKind", "APPROVER"),
                        Map.of("userId", secondLeader.id(), "lineKind", "APPROVER")))).path("id").asLong();
    }

    /** 문서번호 발급 행. 상신이 실패하면 번호도 되돌아가야 한다. */
    private List<Map<String, Object>> sequences() {
        return jdbc.queryForList("SELECT * FROM doc_no_sequences ORDER BY prefix,doc_year");
    }
}
