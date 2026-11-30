package com.minierp.backend.experiment.concurrency;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 변형(운영 코드 패치)마다 한 번 실행한다. 결과가 좋고 나쁨은 판정하지 않고 기록한다.
 * 선언한 변형의 패치가 실제로 적용됐는지만 실행한 SQL과 격리 수준으로 확인한다.
 */
@Testcontainers
@EnabledIfSystemProperty(named = "concurrency.experiment", matches = "true")
class DocumentConcurrencyExperiment extends ConcurrencyExperimentSupport {
    @Container
    static final MariaDBContainer<?> DATABASE = container();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("spring.datasource.driver-class-name", DATABASE::getDriverClassName);
    }

    private record Expected(boolean userLock, boolean documentLock, boolean pendingCondition, String isolation) {
    }

    private static final Map<String, Expected> VARIANTS = Map.of(
            "V1", new Expected(true, true, true, "READ_COMMITTED"),
            "V2", new Expected(false, true, true, "READ_COMMITTED"),
            "V3", new Expected(false, true, false, "READ_COMMITTED"),
            "V4", new Expected(true, true, true, "REPEATABLE_READ"),
            "V2b", new Expected(false, false, true, "READ_COMMITTED"),
            "V3b", new Expected(false, false, false, "READ_COMMITTED"),
            "F1", new Expected(true, true, true, "READ_COMMITTED"));

    private final List<Timeline.Event> observed = new ArrayList<>();

    private record Prepared(List<Call> calls, java.util.function.Function<Race, Map<String, Object>> verify) {
    }

    private interface Scenario {
        Prepared prepare(int trial);
    }

    @Test
    void measure() throws Exception {
        String variant = System.getProperty("concurrency.variant", "");
        assertThat(VARIANTS).containsKey(variant);
        assertForeignKeyIndex(DATABASE, variant);
        int trials = Integer.getInteger("concurrency.trials", 10);
        Map<String, Scenario> scenarios = new LinkedHashMap<>();
        scenarios.put("S1", trial -> sameDocumentApproval());
        scenarios.put("S2", trial -> approvalAgainstWithdrawal());
        scenarios.put("S3a", trial -> twoSubmissionsOneBalance());
        scenarios.put("S3b", trial -> twoApprovalsOneDrafter());
        scenarios.put("S4", trial -> eightSubmissions());
        try (var output = new ExperimentOutput("matrix", variant, databaseSettings(DATABASE))) {
            for (var scenario : scenarios.entrySet()) {
                for (int trial = 1; trial <= trials; trial++) {
                    organization();
                    var prepared = scenario.getValue().prepare(trial);
                    var race = race(prepared.calls());
                    observed.addAll(race.events());
                    output.events(scenario.getKey(), trial, race.zero(), race.events());
                    var row = new LinkedHashMap<String, Object>();
                    row.put("scenario", scenario.getKey());
                    row.put("trial", trial);
                    row.put("requests", summarize(race));
                    row.putAll(prepared.verify().apply(race));
                    output.trial(row);
                }
            }
        }
        assertVariantApplied(VARIANTS.get(variant));
    }

    private void assertVariantApplied(Expected expected) {
        assertThat(observed.stream().anyMatch(event -> event.step.equals("user_lock")))
                .as("사용자 행 잠금").isEqualTo(expected.userLock());
        assertThat(observed.stream().anyMatch(event -> event.step.equals("document_lock")))
                .as("문서 행 잠금").isEqualTo(expected.documentLock());
        var lineUpdates = observed.stream().filter(event -> event.step.equals("line_action_update")).toList();
        assertThat(lineUpdates).isNotEmpty()
                .allMatch(event -> event.sql.contains("status='pending'") == expected.pendingCondition());
        // 인증 필터도 같은 요청 스레드에서 조회 트랜잭션을 연다. 문서를 읽은 업무 트랜잭션만 본다.
        var business = observed.stream().filter(event -> event.step.equals("document_read"))
                .map(event -> event.connection).collect(java.util.stream.Collectors.toSet());
        var isolation = new TreeSet<>(observed.stream()
                .filter(event -> event.step.equals("tx_begin") && business.contains(event.connection))
                .map(event -> event.note).toList());
        assertThat(isolation).as("격리 수준").contains("isolation=" + expected.isolation())
                .doesNotContain("isolation=" + (expected.isolation().equals("READ_COMMITTED")
                        ? "REPEATABLE_READ" : "READ_COMMITTED"));
    }

    private static long successes(Race race) {
        return race.replies().stream().filter(reply -> reply.status() == 200).count();
    }

    private BigDecimal balance(Person drafter) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(days),0) FROM leave_ledger WHERE user_id=?",
                BigDecimal.class, drafter.id());
    }

    private static Map<String, Object> verdict(List<String> violations, Object state, BigDecimal balance) {
        var result = new LinkedHashMap<String, Object>();
        result.put("violations", violations);
        result.put("balance", balance);
        result.put("documents", state);
        return result;
    }

    private static void balanceIs(List<String> violations, BigDecimal actual, int expected) {
        if (actual.compareTo(BigDecimal.valueOf(expected)) != 0) {
            violations.add("잔여 " + actual.toPlainString() + "일 (기대 " + expected + ")");
        }
    }

    private long submittedLeave(Person drafter, int week, int days) {
        long id = draftLeave(drafter, week, days);
        submit(drafter, id);
        return id;
    }

    private Prepared sameDocumentApproval() {
        var drafter = drafter(10);
        long id = submittedLeave(drafter, 0, 1);
        return new Prepared(List.of(new Call("A", "approve", path(id, "approve"), leader),
                new Call("B", "approve", path(id, "approve"), leader)), race -> {
            var state = DocumentSnapshot.read(jdbc, id);
            var violations = new ArrayList<>(state.inconsistencies(true));
            if (successes(race) != 1) {
                violations.add("200 응답 " + successes(race) + "개 (기대 1)");
            }
            balanceIs(violations, balance(drafter), 9);
            return verdict(violations, List.of(state.summary()), balance(drafter));
        });
    }

    private Prepared approvalAgainstWithdrawal() {
        var drafter = drafter(10);
        long id = submittedLeave(drafter, 0, 1);
        return new Prepared(List.of(new Call("A", "approve", path(id, "approve"), leader),
                new Call("B", "withdraw", path(id, "withdraw"), drafter)), race -> {
            var state = DocumentSnapshot.read(jdbc, id);
            var violations = new ArrayList<>(state.inconsistencies(true));
            if (successes(race) != 1) {
                violations.add("200 응답 " + successes(race) + "개 (기대 1)");
            }
            balanceIs(violations, balance(drafter), state.status().equals("WITHDRAWN") ? 10 : 9);
            return verdict(violations, List.of(state.summary()), balance(drafter));
        });
    }

    private Prepared twoSubmissionsOneBalance() {
        var drafter = drafter(2);
        long first = draftLeave(drafter, 0, 2);
        long second = draftLeave(drafter, 1, 2);
        return new Prepared(List.of(new Call("A", "submit", path(first, "submit"), drafter),
                new Call("B", "submit", path(second, "submit"), drafter)), race -> {
            var violations = new ArrayList<String>();
            var states = new ArrayList<Map<String, Object>>();
            int submitted = 0;
            for (long id : List.of(first, second)) {
                var state = DocumentSnapshot.read(jdbc, id);
                violations.addAll(state.inconsistencies(true));
                states.add(state.summary());
                submitted += state.status().equals("DRAFT") ? 0 : 1;
            }
            if (successes(race) != 1) {
                violations.add("200 응답 " + successes(race) + "개 (기대 1)");
            }
            var left = balance(drafter);
            if (left.signum() < 0) {
                violations.add("잔여 연차 음수 " + left.toPlainString());
            }
            balanceIs(violations, left, 2 - 2 * submitted);
            return verdict(violations, states, left);
        });
    }

    private Prepared twoApprovalsOneDrafter() {
        var drafter = drafter(4);
        long first = submittedLeave(drafter, 0, 2);
        head(secondLeader);
        long second = submittedLeave(drafter, 1, 2);
        head(leader);
        assertThat(jdbc.queryForList("""
                SELECT approver_id FROM approval_lines WHERE document_id IN (?,?) ORDER BY document_id
                """, Long.class, first, second)).containsExactly(leader.id(), secondLeader.id());
        return new Prepared(List.of(new Call("A", "approve", path(first, "approve"), leader),
                new Call("B", "approve", path(second, "approve"), secondLeader)), race -> {
            var violations = new ArrayList<String>();
            var states = new ArrayList<Map<String, Object>>();
            for (long id : List.of(first, second)) {
                var state = DocumentSnapshot.read(jdbc, id);
                violations.addAll(state.inconsistencies(true));
                states.add(state.summary());
            }
            if (successes(race) != 2) {
                violations.add("200 응답 " + successes(race) + "개 (기대 2)");
            }
            balanceIs(violations, balance(drafter), 0);
            return verdict(violations, states, balance(drafter));
        });
    }

    private Prepared eightSubmissions() {
        var calls = new ArrayList<Call>();
        var ids = new ArrayList<Long>();
        for (int i = 1; i <= 8; i++) {
            var drafter = drafter(0);
            long id = draftGeneral(drafter, null);
            ids.add(id);
            calls.add(new Call("R" + i, "submit", path(id, "submit"), drafter));
        }
        return new Prepared(calls, race -> {
            var violations = new ArrayList<String>();
            var states = new ArrayList<Map<String, Object>>();
            for (long id : ids) {
                var state = DocumentSnapshot.read(jdbc, id);
                violations.addAll(state.inconsistencies(false));
                states.add(state.summary());
            }
            if (successes(race) != 8) {
                violations.add("200 응답 " + successes(race) + "개 (기대 8)");
            }
            long duplicates = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM (SELECT doc_no FROM approval_documents WHERE doc_no IS NOT NULL
                      GROUP BY doc_no HAVING COUNT(*)>1) d
                    """, Long.class);
            if (duplicates != 0) {
                violations.add("문서번호 중복 " + duplicates + "건");
            }
            return verdict(violations, states, null);
        });
    }
}
