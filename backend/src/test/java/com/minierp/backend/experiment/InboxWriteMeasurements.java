package com.minierp.backend.experiment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minierp.backend.domain.approval.dto.ApprovalDocumentResponseDto;
import com.minierp.backend.domain.approval.dto.DocumentRequest;
import com.minierp.backend.domain.approval.service.DocumentService;
import com.minierp.backend.support.JdbcProbe;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import static com.minierp.backend.experiment.InboxReadMeasurements.Latency;
import static org.assertj.core.api.Assertions.assertThat;

final class InboxWriteMeasurements {
    private final JdbcTemplate jdbc;
    private final DocumentService documents;
    private final DocumentRequest request;

    InboxWriteMeasurements(JdbcTemplate jdbc, DocumentService documents, ObjectMapper json) {
        this.jdbc = jdbc;
        this.documents = documents;
        this.request = new DocumentRequest("GENERAL", "쓰기 측정 품의", json.createObjectNode()
                .put("content", "결재함 실험 쓰기 기준선"), null);
    }

    record Counters(Long innodbRowsInserted, Long innodbRowsUpdated, long jdbcInsertReportedRows,
                    long jdbcUpdateReportedRows, long handlerWrite, long handlerUpdate,
                    long bufferPoolWriteRequests, long lsnCurrent) {
    }

    record Stage(Latency latency, List<Counters> counterSamples) {
    }

    record TableSize(String table, long dataLength, long indexLength) {
    }

    record EngineActivity(long bufferPoolWriteRequests, long lsnCurrent) {
    }

    record Result(List<TableSize> sizesBeforeWrites, EngineActivity diagnosticControl,
                  Stage submit, Stage approveFirst, Stage approveFinal) {
    }

    private record Operation(long actor, String expectedStatus, Supplier<ApprovalDocumentResponseDto> run) {
    }

    Result measure(int warmups, int samples) {
        var sizes = tableSizes();
        List<List<Long>> timings = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        List<List<Counters>> counters = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (int sample = -warmups; sample < samples; sample++) {
            var operations = operationsForNewDraft();
            for (int stage = 0; stage < operations.size(); stage++) {
                var operation = operations.get(stage);
                var elapsed = asActor(operation.actor(), () -> time(operation));
                if (sample >= 0) {
                    timings.get(stage).add(elapsed);
                }
            }
        }
        var idleBefore = status();
        var idleAfter = status();
        assertThat(delta(idleBefore, idleAfter, "handler_write")).isZero();
        assertThat(delta(idleBefore, idleAfter, "handler_update")).isZero();
        var control = engineActivity(idleBefore, idleAfter);
        for (int sample = 0; sample < samples; sample++) {
            var operations = operationsForNewDraft();
            for (int stage = 0; stage < operations.size(); stage++) {
                var operation = operations.get(stage);
                counters.get(stage).add(asActor(operation.actor(), () -> measureCounters(operation)));
            }
        }
        return new Result(sizes, control, new Stage(Latency.of(timings.get(0)), counters.get(0)),
                new Stage(Latency.of(timings.get(1)), counters.get(1)),
                new Stage(Latency.of(timings.get(2)), counters.get(2)));
    }

    private List<Operation> operationsForNewDraft() {
        long id = asActor(InboxExperimentData.EMPLOYEE, () -> documents.createDocument(request)).id();
        return List.of(
                new Operation(InboxExperimentData.EMPLOYEE, "IN_PROGRESS", () -> documents.submitDocument(id)),
                new Operation(InboxExperimentData.LEADER, "IN_PROGRESS", () -> documents.decideDocument(id, true, null)),
                new Operation(InboxExperimentData.CHIEF, "APPROVED", () -> documents.decideDocument(id, true, null)));
    }

    private static long time(Operation operation) {
        long start = System.nanoTime();
        var result = operation.run().get();
        long elapsed = System.nanoTime() - start;
        assertThat(result.status()).isEqualTo(operation.expectedStatus());
        return elapsed;
    }

    private Counters measureCounters(Operation operation) {
        Map<String, Long> before = status();
        long inserts;
        long updates;
        try (var trace = JdbcProbe.start()) {
            assertThat(operation.run().get().status()).isEqualTo(operation.expectedStatus());
            inserts = reportedRows(trace, "insert ");
            updates = reportedRows(trace, "update ");
        }
        Map<String, Long> after = status();
        assertThat(after.keySet()).isEqualTo(before.keySet());
        long handlerWrite = delta(before, after, "handler_write");
        long handlerUpdate = delta(before, after, "handler_update");
        var engine = engineActivity(before, after);
        return new Counters(delta(before, after, "innodb_rows_inserted"), delta(before, after, "innodb_rows_updated"),
                inserts, updates, handlerWrite, handlerUpdate, engine.bufferPoolWriteRequests(), engine.lsnCurrent());
    }

    private static long reportedRows(JdbcProbe.Trace trace, String verb) {
        return trace.queries.stream().filter(query -> query.sql.startsWith(verb))
                .mapToLong(query -> query.updates).sum();
    }

    private Map<String, Long> status() {
        Map<String, Long> counters = new LinkedHashMap<>();
        jdbc.query("""
                SHOW GLOBAL STATUS WHERE Variable_name IN
                  ('Innodb_rows_inserted','Innodb_rows_updated','Handler_write','Handler_update',
                   'Innodb_buffer_pool_write_requests','Innodb_lsn_current')
                """, row -> {
            counters.put(row.getString(1).toLowerCase(Locale.ROOT), row.getLong(2));
        });
        assertThat(counters).containsKeys("handler_write", "handler_update",
                "innodb_buffer_pool_write_requests", "innodb_lsn_current");
        return counters;
    }

    private static EngineActivity engineActivity(Map<String, Long> before, Map<String, Long> after) {
        return new EngineActivity(delta(before, after, "innodb_buffer_pool_write_requests"),
                delta(before, after, "innodb_lsn_current"));
    }

    private static Long delta(Map<String, Long> before, Map<String, Long> after, String key) {
        if (!before.containsKey(key)) {
            return null;
        }
        long value = after.get(key) - before.get(key);
        assertThat(value).as(key).isNotNegative();
        return value;
    }

    private List<TableSize> tableSizes() {
        var sizes = jdbc.query("""
                SELECT TABLE_NAME, DATA_LENGTH, INDEX_LENGTH
                FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
                  AND TABLE_NAME IN ('approval_documents','approval_lines') ORDER BY TABLE_NAME
                """, (row, number) -> new TableSize(row.getString(1), row.getLong(2), row.getLong(3)));
        assertThat(sizes).extracting(TableSize::table).containsExactly("approval_documents", "approval_lines");
        return sizes;
    }

    private static <T> T asActor(long id, Supplier<T> call) {
        var previous = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(Long.toString(id), null, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            return call.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
