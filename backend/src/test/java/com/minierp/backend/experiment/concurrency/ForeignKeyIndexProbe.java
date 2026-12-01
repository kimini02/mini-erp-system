package com.minierp.backend.experiment.concurrency;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * approval_lines.approver_id 외래 키가 어느 인덱스를 쓰는지, 어떤 문장이 결재자 사용자 행을 기다리는지 확인한다.
 * <ol>
 * <li>구조: SHOW CREATE TABLE, InnoDB 인덱스 순서(INDEX_ID), 외래 키 사전(인덱스 열이 없음을 남기려고)</li>
 * <li>외래 키 오류 기록: 없는 사용자를 넣어 "in child table, in index ..."를 읽는다</li>
 * <li>잠금 탐침: 다른 연결이 결재자 사용자 행을 X로 잡은 동안 각 문장이 기다리는지(대기 제한 2초)</li>
 * <li>고아 행 탐침: 외래 키 확인을 끄고 없는 사용자를 가리키는 줄을 만든 뒤 상태만 바꿔 외래 키 확인이 도는지</li>
 * <li>DDL 경로(V1만): 단독 인덱스 추가, 외래 키 재생성, 결재함 인덱스 재생성 단계마다 외래 키 인덱스</li>
 * </ol>
 */
@Testcontainers
@EnabledIfSystemProperty(named = "concurrency.experiment", matches = "true")
class ForeignKeyIndexProbe extends ConcurrencyExperimentSupport {
    @Container
    static final MariaDBContainer<?> DATABASE = container();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("spring.datasource.driver-class-name", DATABASE::getDriverClassName);
    }

    private static final long MISSING_USER = Long.MAX_VALUE;

    private record Fixture(long document, long drafter, long approver, long line) {
    }

    @Test
    void measure() throws Exception {
        String variant = System.getProperty("concurrency.variant", "");
        assertThat(variant).isIn("V1", "F1");
        try (var output = new ExperimentOutput("fk-probe", variant, databaseSettings(DATABASE))) {
            output.trial(section("structure", structure()));
            String index = approverForeignKeyIndex(DATABASE);
            var errorLines = InnoDbMonitor.describingLines(
                    InnoDbMonitor.section(InnoDbMonitor.status(DATABASE), "LATEST FOREIGN KEY ERROR"));
            output.trial(section("foreign-key-error", Map.of("childIndex", String.valueOf(index),
                    "lines", errorLines)));
            Files.writeString(output.directory.resolve("fk-errors.txt"),
                    "### 초기 상태\n" + String.join("\n", errorLines) + "\n\n", StandardCharsets.UTF_8);

            var fixture = fixture();
            for (var probe : probes(fixture)) {
                output.trial(probe);
            }
            output.trial(section("orphan", orphan(fixture, output)));
            if (variant.equals("V1")) {
                for (var step : ddlPath(output)) {
                    output.trial(step);
                }
            }
            assertThat(index).isEqualTo(variant.equals("F1") ? "idx_approval_lines_approver"
                    : "idx_approval_lines_turn");
        }
    }

    /** information_schema.INNODB_SYS_*는 PROCESS 권한이 필요하다. */
    private static org.springframework.jdbc.core.JdbcTemplate root() {
        return new org.springframework.jdbc.core.JdbcTemplate(new org.springframework.jdbc.datasource
                .DriverManagerDataSource(DATABASE.getJdbcUrl(), "root", DATABASE.getPassword()));
    }

    private static Map<String, Object> section(String name, Map<String, Object> values) {
        var row = new LinkedHashMap<String, Object>();
        row.put("probe", name);
        row.putAll(values);
        return row;
    }

    private Map<String, Object> structure() {
        var result = new LinkedHashMap<String, Object>();
        result.put("showCreateTable", jdbc.queryForMap("SHOW CREATE TABLE approval_lines").get("Create Table"));
        result.put("innodbIndexes", indexes());
        result.put("innodbForeign", root().queryForList("""
                SELECT f.ID,f.FOR_NAME,f.REF_NAME,f.N_COLS,c.FOR_COL_NAME,c.REF_COL_NAME
                FROM information_schema.INNODB_SYS_FOREIGN f
                JOIN information_schema.INNODB_SYS_FOREIGN_COLS c ON c.ID=f.ID
                WHERE f.FOR_NAME=CONCAT(DATABASE(),'/approval_lines') ORDER BY f.ID,c.POS
                """));
        return result;
    }

    /** InnoDB 사전의 인덱스 순서. 외래 키는 첫 열이 맞는 인덱스 중 이 순서의 첫 번째를 쓴다고 알려져 있어 함께 남긴다. */
    private List<Map<String, Object>> indexes() {
        return root().queryForList("""
                SELECT i.INDEX_ID,i.NAME,i.N_FIELDS
                FROM information_schema.INNODB_SYS_INDEXES i
                JOIN information_schema.INNODB_SYS_TABLES t ON t.TABLE_ID=i.TABLE_ID
                WHERE t.NAME=CONCAT(DATABASE(),'/approval_lines') ORDER BY i.INDEX_ID
                """);
    }

    /** 결재자 B가 들어간 기안 문서 하나. 결재 줄은 PENDING으로 둔다. */
    private Fixture fixture() {
        var drafter = drafter(0);
        var approver = drafter(0);
        long document = draftGeneral(drafter, approver);
        long line = jdbc.queryForObject("SELECT id FROM approval_lines WHERE document_id=? AND approver_id=?",
                Long.class, document, approver.id());
        jdbc.update("UPDATE approval_lines SET status='PENDING' WHERE id=?", line);
        return new Fixture(document, drafter.id(), approver.id(), line);
    }

    private List<Map<String, Object>> probes(Fixture f) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(lockProbe("line_action_update", f.approver(),
                "UPDATE approval_lines SET status='APPROVED',acted_at=NOW(6),comment=NULL WHERE id=? AND status='PENDING'",
                f.line()));
        rows.add(lockProbe("line_comment_update", f.approver(),
                "UPDATE approval_lines SET acted_at=NOW(6),comment='probe' WHERE id=?", f.line()));
        rows.add(lockProbe("line_insert", f.approver(), """
                INSERT INTO approval_lines(document_id,step_order,line_kind,approver_id,approver_name,approver_title,
                  approver_dept,source,status) VALUES(?,97,'APPROVER',?,'probe','probe','probe','MANUAL','WAITING')
                """, f.document(), f.approver()));
        rows.add(lockProbe("history_insert", f.approver(), """
                INSERT INTO approval_histories(document_id,actor_id,action,comment,created_at)
                VALUES(?,?,'PROBE',NULL,NOW(6))
                """, f.document(), f.approver()));
        rows.add(lockProbe("notification_insert", f.approver(), """
                INSERT INTO notifications(user_id,document_id,type,title,link,created_at)
                VALUES(?,?,'PROBE','probe','/',NOW(6))
                """, f.approver(), f.document()));
        rows.add(lockProbe("document_status_update(drafter held)", f.drafter(),
                "UPDATE approval_documents SET status='IN_PROGRESS',version=version+1 WHERE id=?", f.document()));
        return rows;
    }

    /**
     * holder가 사용자 행을 X로 잡은 동안 prober가 문장을 실행한다. 500ms 뒤 InnoDB 상태에서 기다리는 잠금을 읽고,
     * 결과(0=성공, 그 밖은 오류 번호)와 문장 실행 시간을 남긴다. 대기 제한은 2초다. 두 연결 모두 롤백한다.
     */
    private Map<String, Object> lockProbe(String name, long heldUser, String sql, Object... args) throws Exception {
        var row = new LinkedHashMap<String, Object>();
        row.put("probe", "lock:" + name);
        row.put("sql", sql.strip().replaceAll("\\s+", " "));
        var pool = Executors.newSingleThreadExecutor();
        try (Connection holder = InnoDbMonitor.root(DATABASE); Connection prober = InnoDbMonitor.root(DATABASE)) {
            holder.setAutoCommit(false);
            prober.setAutoCommit(false);
            try (Statement statement = prober.createStatement()) {
                statement.execute("SET SESSION innodb_lock_wait_timeout=2");
            }
            try (var lock = holder.prepareStatement("SELECT id FROM users WHERE id=? FOR UPDATE")) {
                lock.setLong(1, heldUser);
                lock.executeQuery().close();
            }
            var result = pool.submit(() -> {
                long start = System.nanoTime();
                int code = 0;
                try (var statement = prober.prepareStatement(sql)) {
                    for (int i = 0; i < args.length; i++) {
                        statement.setObject(i + 1, args[i]);
                    }
                    statement.executeUpdate();
                } catch (SQLException failure) {
                    code = failure.getErrorCode();
                }
                return new double[] {code, (System.nanoTime() - start) / 1e6};
            });
            Thread.sleep(500);
            List<String> waiting = result.isDone() ? List.of() : InnoDbMonitor.waitingLocks(InnoDbMonitor.status(DATABASE));
            var outcome = result.get(10, TimeUnit.SECONDS);
            row.put("errorCode", (int) outcome[0]);
            row.put("statementMillis", outcome[1]);
            row.put("waitingLocks", waiting);
            prober.rollback();
            holder.rollback();
        } finally {
            pool.shutdownNow();
        }
        return row;
    }

    /** 없는 사용자를 가리키는 줄의 상태만 바꾼다. 외래 키 확인이 돌면 1452로 실패한다. */
    private Map<String, Object> orphan(Fixture f, ExperimentOutput output) throws Exception {
        var result = new LinkedHashMap<String, Object>();
        try (Connection connection = InnoDbMonitor.root(DATABASE)) {
            connection.setAutoCommit(false);
            long orphan;
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET SESSION foreign_key_checks=0");
                statement.executeUpdate("""
                        INSERT INTO approval_lines(document_id,step_order,line_kind,approver_id,approver_name,
                          approver_title,approver_dept,source,status)
                        VALUES(%d,96,'APPROVER',%d,'probe','probe','probe','MANUAL','PENDING')
                        """.formatted(f.document(), MISSING_USER), Statement.RETURN_GENERATED_KEYS);
                try (var keys = statement.getGeneratedKeys()) {
                    assertThat(keys.next()).isTrue();
                    orphan = keys.getLong(1);
                }
                statement.execute("SET SESSION foreign_key_checks=1");
            }
            for (var probe : List.of(
                    Map.entry("status_update", "UPDATE approval_lines SET status='APPROVED' WHERE id=" + orphan),
                    Map.entry("comment_update", "UPDATE approval_lines SET comment='probe' WHERE id=" + orphan))) {
                String before = InnoDbMonitor.section(InnoDbMonitor.status(DATABASE), "LATEST FOREIGN KEY ERROR");
                int code = 0;
                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate(probe.getValue());
                } catch (SQLException failure) {
                    code = failure.getErrorCode();
                }
                String after = InnoDbMonitor.section(InnoDbMonitor.status(DATABASE), "LATEST FOREIGN KEY ERROR");
                var row = new LinkedHashMap<String, Object>();
                row.put("errorCode", code);
                row.put("childIndex", after.equals(before) ? null : InnoDbMonitor.childIndex(after));
                result.put(probe.getKey(), row);
                if (!after.equals(before)) {
                    Files.writeString(output.directory.resolve("fk-errors.txt"), "### 고아 행 " + probe.getKey()
                                    + "\n" + String.join("\n", InnoDbMonitor.describingLines(after)) + "\n\n",
                            StandardCharsets.UTF_8, StandardOpenOption.APPEND);
                }
            }
            connection.rollback();
        }
        return result;
    }

    /** 운영에 적용한다면 거칠 DDL을 단계별로 실행하고, 단계마다 외래 키 인덱스와 상태 갱신 대기를 본다. */
    private List<Map<String, Object>> ddlPath(ExperimentOutput output) throws Exception {
        String constraint = jdbc.queryForObject("""
                SELECT CONSTRAINT_NAME FROM information_schema.KEY_COLUMN_USAGE
                WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='approval_lines' AND COLUMN_NAME='approver_id'
                  AND REFERENCED_TABLE_NAME='users'
                """, String.class);
        var steps = new LinkedHashMap<String, List<String>>();
        steps.put("E1 단독 인덱스 추가", List.of(
                "ALTER TABLE approval_lines ADD INDEX idx_approval_lines_approver(approver_id)"));
        steps.put("E2 외래 키 삭제 후 재생성", List.of(
                "ALTER TABLE approval_lines DROP FOREIGN KEY " + constraint,
                "ALTER TABLE approval_lines ADD CONSTRAINT " + constraint
                        + " FOREIGN KEY(approver_id) REFERENCES users(id)"));
        steps.put("E3 결재함 인덱스 삭제", List.of("ALTER TABLE approval_lines DROP INDEX idx_approval_lines_turn"));
        steps.put("E4 결재함 인덱스 재생성", List.of(
                "ALTER TABLE approval_lines ADD INDEX idx_approval_lines_turn(approver_id,status,document_id)"));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var step : steps.entrySet()) {
            try (Connection connection = InnoDbMonitor.root(DATABASE); Statement statement = connection.createStatement()) {
                for (String ddl : step.getValue()) {
                    statement.execute(ddl);
                }
            }
            String index = approverForeignKeyIndex(DATABASE);
            Files.writeString(output.directory.resolve("fk-errors.txt"), "### " + step.getKey() + "\n"
                            + String.join("\n", InnoDbMonitor.describingLines(InnoDbMonitor.section(
                            InnoDbMonitor.status(DATABASE), "LATEST FOREIGN KEY ERROR"))) + "\n\n",
                    StandardCharsets.UTF_8, StandardOpenOption.APPEND);
            var f = fixture();
            var row = new LinkedHashMap<String, Object>();
            row.put("probe", "ddl:" + step.getKey());
            row.put("ddl", step.getValue());
            row.put("childIndex", index);
            row.put("innodbIndexes", indexes());
            row.put("lineActionUpdate", lockProbe("line_action_update", f.approver(),
                    "UPDATE approval_lines SET status='APPROVED',acted_at=NOW(6),comment=NULL WHERE id=? AND status='PENDING'",
                    f.line()));
            rows.add(row);
        }
        return rows;
    }
}
