package com.minierp.backend.experiment;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 문서와 결재선을 넣고 상태를 두 번 바꾸며 쓰기 비용을 잰다. 인덱스 유무를 비교하려는 것이라 서비스
 * 계층을 거치지 않는다. 라운드마다 커밋해 행이 쌓이며, 커밋(fsync)은 측정 구간 밖이다.
 */
final class InboxBulkWriteMeasurements {
    private static final long FIRST_ID = 1_000_000L;

    private InboxBulkWriteMeasurements() {
    }

    record Round(double millis, long lsnBytes, long bufferPoolWriteRequests, long handlerWrite, long handlerUpdate) {
    }

    record Phase(String name, int statementsPerRound, List<Round> rounds) {
    }

    record Result(int documentsPerRound, int linesPerDocument, List<Phase> phases) {
    }

    static Result measure(DataSource dataSource, int documents, int rounds, LocalDateTime at) throws SQLException {
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                var users = jdbc.queryForList("SELECT id,department_id FROM users ORDER BY id");
                long form = jdbc.queryForObject("SELECT MIN(id) FROM approval_forms", Long.class);
                List<Phase> phases = List.of(
                        new Phase("document-insert", documents, new ArrayList<>()),
                        new Phase("line-insert", documents * 2, new ArrayList<>()),
                        new Phase("line-status-update", documents * 4, new ArrayList<>()),
                        new Phase("document-status-update", documents * 2, new ArrayList<>()));
                for (int round = 0; round < rounds; round++) {
                    long first = FIRST_ID + (long) round * documents;
                    long last = first + documents - 1;
                    List<Long> ids = IntStream.range(0, documents).mapToObj(index -> first + index).toList();
                    List<Object[]> newDocuments = ids.stream().map(id -> {
                        var drafter = users.get((int) (id % users.size()));
                        return new Object[] {id, form, drafter.get("id"), drafter.get("department_id"), at};
                    }).toList();
                    phases.get(0).rounds().add(measureRound(jdbc, () -> jdbc.batchUpdate("""
                            INSERT INTO approval_documents(id,form_id,drafter_id,drafter_dept_id,title,status,
                              created_at)
                            VALUES (?,?,?,?,'쓰기 측정','DRAFT',?)
                            """, newDocuments)));
                    List<Object[]> newLines = new ArrayList<>();
                    for (long id : ids) {
                        for (int step = 1; step <= 2; step++) {
                            newLines.add(new Object[] {id, step,
                                    users.get((int) ((id * 31 + step * 97L) % users.size())).get("id")});
                        }
                    }
                    phases.get(1).rounds().add(measureRound(jdbc, () -> jdbc.batchUpdate("""
                            INSERT INTO approval_lines(document_id,step_order,line_kind,approver_id,approver_name,
                              approver_title,approver_dept,source,status)
                            VALUES (?,?,'APPROVER',?,'쓰기 사원','사원','실험팀','FORM','WAITING')
                            """, newLines)));
                    var lineIds = jdbc.queryForList(
                            "SELECT id FROM approval_lines WHERE document_id BETWEEN ? AND ? ORDER BY id",
                            Long.class, first, last);
                    assertThat(lineIds).hasSize(documents * 2);
                    phases.get(2).rounds().add(measureRound(jdbc, () -> {
                        jdbc.batchUpdate("UPDATE approval_lines SET status='PENDING' WHERE id=?",
                                lineIds.stream().map(id -> new Object[] {id}).toList());
                        jdbc.batchUpdate("UPDATE approval_lines SET status='APPROVED',acted_at=? WHERE id=?",
                                lineIds.stream().map(id -> new Object[] {at, id}).toList());
                    }));
                    phases.get(3).rounds().add(measureRound(jdbc, () -> {
                        jdbc.batchUpdate("UPDATE approval_documents SET status='IN_PROGRESS' WHERE id=?",
                                ids.stream().map(id -> new Object[] {id}).toList());
                        jdbc.batchUpdate("UPDATE approval_documents SET status='APPROVED',completed_at=? WHERE id=?",
                                ids.stream().map(id -> new Object[] {at, id}).toList());
                    }));
                    connection.commit();
                }
                assertThat(jdbc.queryForObject("""
                        SELECT COUNT(*) FROM approval_documents WHERE id>=? AND status='APPROVED'
                        """, Long.class, FIRST_ID)).isEqualTo((long) documents * rounds);
                return new Result(documents, 2, phases);
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }
    }

    private static Round measureRound(JdbcTemplate jdbc, Runnable work) {
        var before = status(jdbc);
        long start = System.nanoTime();
        work.run();
        long elapsed = System.nanoTime() - start;
        var after = status(jdbc);
        return new Round(elapsed / 1e6, delta(before, after, "innodb_lsn_current"),
                delta(before, after, "innodb_buffer_pool_write_requests"),
                delta(before, after, "handler_write"), delta(before, after, "handler_update"));
    }

    private static Map<String, Long> status(JdbcTemplate jdbc) {
        Map<String, Long> counters = new LinkedHashMap<>();
        jdbc.query("""
                SHOW GLOBAL STATUS WHERE Variable_name IN
                  ('Handler_write','Handler_update','Innodb_buffer_pool_write_requests','Innodb_lsn_current')
                """, row -> {
            counters.put(row.getString(1).toLowerCase(Locale.ROOT), row.getLong(2));
        });
        assertThat(counters).hasSize(4);
        return counters;
    }

    private static long delta(Map<String, Long> before, Map<String, Long> after, String key) {
        long value = after.get(key) - before.get(key);
        assertThat(value).as(key).isNotNegative();
        return value;
    }
}
