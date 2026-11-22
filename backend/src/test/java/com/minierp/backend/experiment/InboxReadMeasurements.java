package com.minierp.backend.experiment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minierp.backend.domain.approval.repository.InboxRepository;
import com.minierp.backend.global.persistence.SqlStore;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static com.minierp.backend.global.persistence.SqlStore.number;
import static org.assertj.core.api.Assertions.assertThat;

final class InboxReadMeasurements {
    private static final String TABLES =
            "approval_documents,approval_lines,approval_forms,users,positions,departments";
    private final NamedParameterJdbcTemplate jdbc;
    private final QueryProbe probe;
    private final InboxRepository repository;
    private final ObjectMapper json;
    private final Path output;
    private final int warmups;
    private final int samples;

    InboxReadMeasurements(
            NamedParameterJdbcTemplate jdbc, ObjectMapper json, Path output, int warmups, int samples) {
        this.jdbc = jdbc;
        this.probe = new QueryProbe(jdbc);
        this.repository = new InboxRepository(probe);
        this.json = json;
        this.output = output;
        this.warmups = warmups;
        this.samples = samples;
    }

    record Latency(int samples, double medianMs, double p95Ms, double maxMs) {
        static Latency of(List<Long> nanos) {
            var sorted = nanos.stream().sorted(Comparator.naturalOrder()).toList();
            int size = sorted.size();
            double median = size % 2 == 0
                    ? (sorted.get(size / 2 - 1) / 1e6 + sorted.get(size / 2) / 1e6) / 2
                    : sorted.get(size / 2) / 1e6;
            return new Latency(size, median, sorted.get((int) Math.ceil(.95 * size) - 1) / 1e6,
                    sorted.get(size - 1) / 1e6);
        }
    }

    record PlanRead(String path, String table, String key, Double rRows, Double rLoops) {
    }

    record Plan(String rawFile, String signature, String firstTable, boolean filesort, List<PlanRead> tables) {
    }

    record SqlResult(
            String statement, Latency latency, long handlerReads, Map<String, Long> handlerDeltas, Plan plan) {
    }

    record ReadResult(
            String actor, String scenario, long total, int pageRows, Map<String, Object> badgeCounts,
            Latency repositoryLatency, List<SqlResult> sql) {
    }

    record StabilitySample(
            int iteration, Map<String, Plan> plans, List<Map<String, Object>> indexStats,
            List<Map<String, Object>> analyzeTable) {
    }

    List<ReadResult> measure() throws IOException {
        assertThat(probe.counterDelta(probe.counters(), probe.counters()).values())
                .as("SHOW SESSION STATUS 자체의 Handler_read 변화").allMatch(delta -> delta == 0);
        List<ReadResult> results = new ArrayList<>();
        for (var actor : actors().entrySet()) {
            String name = actor.getKey();
            long id = actor.getValue();
            var badge = measure(name, "badge", () -> repository.counts(id), List.of("counts"));
            results.add(badge);
            for (String scenario : List.of("done", "done-offset-1000", "todo", "done-notebook")) {
                String box = scenario.equals("todo") ? "todo" : "done";
                String keyword = scenario.equals("done-notebook") ? "노트북" : null;
                int page = scenario.equals("done-offset-1000") ? 50 : 0;
                var result = measure(name, scenario, () -> repository.search(id, box, null, keyword, page, 20),
                        List.of("count", "page", "lines"));
                if (scenario.equals("done")) {
                    assertThat(result.total()).isEqualTo(badge.total());
                }
                results.add(result);
            }
        }
        results.add(measure("hr", "reference", () -> repository.search(
                InboxExperimentData.HR, "reference", null, null, 0, 20), List.of("count", "page", "lines")));
        return results;
    }

    private static Map<String, Long> actors() {
        Map<String, Long> actors = new LinkedHashMap<>();
        actors.put("chief", InboxExperimentData.CHIEF);
        actors.put("leader", InboxExperimentData.LEADER);
        actors.put("employee", InboxExperimentData.EMPLOYEE);
        return actors;
    }

    private ReadResult measure(
            String actor, String scenario, Supplier<Map<String, Object>> call, List<String> labels) throws IOException {
        for (int i = 0; i < warmups; i++) {
            call.get();
        }
        List<Long> repositoryTimes = new ArrayList<>();
        List<List<Long>> sqlTimes = new ArrayList<>();
        Invocation expected = null;
        for (int i = 0; i < samples; i++) {
            Invocation sample = probe.invoke(call, false);
            repositoryTimes.add(sample.nanos());
            if (i == 0) {
                expected = sample;
                sample.calls().forEach(statement -> sqlTimes.add(new ArrayList<>()));
            }
            assertSameQueries(expected, sample);
            for (int j = 0; j < sample.calls().size(); j++) {
                sqlTimes.get(j).add(sample.calls().get(j).nanos());
            }
        }
        long sessionBefore = connectionId();
        Invocation diagnostic = probe.invoke(call, true);
        assertThat(connectionId()).as("계측 세션 유지").isEqualTo(sessionBefore);
        assertSameQueries(expected, diagnostic);
        var returned = diagnostic.value();
        long total = number(returned, scenario.equals("badge") ? "done" : "total");
        int pageRows = scenario.equals("badge") ? 0 : ((List<?>) returned.get("content")).size();
        if (scenario.equals("badge")) {
            assertThat(diagnostic.calls()).hasSize(1);
        } else {
            assertThat(diagnostic.calls()).hasSize(pageRows == 0 ? 2 : 3);
            assertThat(pageRows).isBetween(0, 20);
        }
        List<SqlResult> statements = new ArrayList<>();
        for (int i = 0; i < diagnostic.calls().size(); i++) {
            Query query = diagnostic.calls().get(i);
            String label = labels.get(i);
            long reads = query.handlerDeltas().values().stream().mapToLong(Long::longValue).sum();
            Plan plan = plan(query, actor + "-" + scenario + "-" + label + ".json");
            statements.add(new SqlResult(label, Latency.of(sqlTimes.get(i)), reads, query.handlerDeltas(), plan));
        }
        return new ReadResult(actor, scenario, total, pageRows, scenario.equals("badge") ? returned : Map.of(),
                Latency.of(repositoryTimes), statements);
    }

    private static void assertSameQueries(Invocation a, Invocation b) {
        assertThat(b.calls()).hasSameSizeAs(a.calls());
        for (int index = 0; index < a.calls().size(); index++) {
            assertThat(b.calls().get(index).sql()).isEqualTo(a.calls().get(index).sql());
            assertThat(b.calls().get(index).bindings()).isEqualTo(a.calls().get(index).bindings());
        }
    }

    private long connectionId() {
        return jdbc.getJdbcTemplate().queryForObject("SELECT CONNECTION_ID()", Long.class);
    }

    List<Map<String, Object>> analyzeTables() {
        var rows = jdbc.getJdbcTemplate().queryForList("ANALYZE TABLE " + TABLES);
        assertThat(rows).hasSize(6).allSatisfy(row -> {
            assertThat(row.get("Msg_type")).isEqualTo("status");
            assertThat(row.get("Msg_text")).isEqualTo("OK");
        });
        return rows;
    }

    List<StabilitySample> stability(int iterations) throws IOException {
        List<StabilitySample> result = new ArrayList<>();
        Map<String, Long> actors = Map.of("chief", InboxExperimentData.CHIEF, "leader", InboxExperimentData.LEADER);
        for (int iteration = 1; iteration <= iterations; iteration++) {
            var analyze = analyzeTables();
            var stats = jdbc.getJdbcTemplate().queryForList("""
                    SELECT table_name,index_name,stat_name,stat_value,sample_size,stat_description,
                           CAST(last_update AS CHAR) AS last_update
                    FROM mysql.innodb_index_stats WHERE database_name=DATABASE()
                      AND table_name IN ('approval_documents','approval_lines','approval_forms','users',
                                         'positions','departments')
                    ORDER BY table_name,index_name,stat_name
                    """);
            assertThat(stats).isNotEmpty();
            Map<String, Plan> plans = new LinkedHashMap<>();
            for (String actor : List.of("chief", "leader")) {
                var calls = probe.invoke(() -> repository.search(actors.get(actor), "done", null, null, 0, 20),
                        false).calls();
                for (int i = 0; i < 2; i++) {
                    String name = actor + "-" + (i == 0 ? "count" : "page");
                    plans.put(name, plan(calls.get(i), "stability-" + iteration + "-" + name + ".json"));
                }
            }
            result.add(new StabilitySample(iteration, plans, stats, analyze));
        }
        return result;
    }

    private Plan plan(Query query, String filename) throws IOException {
        String raw = jdbc.queryForObject("ANALYZE FORMAT=JSON " + query.sql(), query.bindings(), String.class);
        Files.writeString(output.resolve(filename), raw);
        JsonNode tree = json.readTree(raw);
        List<PlanRead> tables = new ArrayList<>();
        collectPlanReads(tree, "", tables);
        String first = tables.stream().filter(node -> !node.path().contains("/subqueries/")
                        && !node.path().contains("/materialized/"))
                .map(PlanRead::table).findFirst().orElse(null);
        // Paths keep the SQL blocks distinct, even when multiple subqueries use the same aliases.
        String signature = String.join(" > ", tables.stream().map(node -> node.path() + "=" + node.table()).toList());
        return new Plan(filename, signature, first, !tree.findValues("filesort").isEmpty(), tables);
    }

    private static void collectPlanReads(JsonNode node, String path, List<PlanRead> tables) {
        if (node.isObject()) {
            if (node.has("table_name")) {
                tables.add(new PlanRead(path, node.get("table_name").asText(), node.path("key").asText(null),
                        nullableNumber(node, "r_rows"), nullableNumber(node, "r_loops")));
            }
            node.fields().forEachRemaining(entry ->
                    collectPlanReads(entry.getValue(), path + "/" + entry.getKey(), tables));
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                collectPlanReads(node.get(i), path + "/" + i, tables);
            }
        }
    }

    private static Double nullableNumber(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isNumber() ? value.asDouble() : null;
    }

    private record Query(String sql, Map<String, ?> bindings, long nanos, Map<String, Long> handlerDeltas) {
    }

    private record Invocation(long nanos, List<Query> calls, Map<String, Object> value) {
    }

    private static final class QueryProbe extends SqlStore {
        private final NamedParameterJdbcTemplate jdbc;
        private List<Query> calls;
        private boolean diagnostic;

        private QueryProbe(NamedParameterJdbcTemplate jdbc) {
            super(jdbc);
            this.jdbc = jdbc;
        }

        private Invocation invoke(Supplier<Map<String, Object>> call, boolean countHandlers) {
            assertThat(calls).isNull();
            calls = new ArrayList<>();
            diagnostic = countHandlers;
            try {
                long start = System.nanoTime();
                var value = call.get();
                return new Invocation(System.nanoTime() - start, List.copyOf(calls), value);
            } finally {
                calls = null;
                diagnostic = false;
            }
        }

        @Override
        public long count(String sql, Map<String, ?> args) {
            return query(sql, args, () -> super.count(sql, args));
        }

        @Override
        public List<Map<String, Object>> rows(String sql, Map<String, ?> args) {
            return query(sql, args, () -> super.rows(sql, args));
        }

        private <T> T query(String sql, Map<String, ?> bindings, Supplier<T> operation) {
            if (calls == null) {
                return operation.get();
            }
            var before = diagnostic ? counters() : Map.<String, Long>of();
            long start = System.nanoTime();
            T value = operation.get();
            long elapsed = System.nanoTime() - start;
            var delta = diagnostic ? counterDelta(before, counters()) : Map.<String, Long>of();
            calls.add(new Query(sql, new LinkedHashMap<>(bindings), elapsed, delta));
            return value;
        }

        private Map<String, Long> counters() {
            Map<String, Long> result = new LinkedHashMap<>();
            jdbc.getJdbcTemplate().query("SHOW SESSION STATUS LIKE 'Handler_read_%'", rs -> {
                String name = rs.getString(1);
                if (name.startsWith("Handler_read_")) {
                    result.put(name, rs.getLong(2));
                }
            });
            assertThat(result).isNotEmpty();
            return result;
        }

        private Map<String, Long> counterDelta(Map<String, Long> before, Map<String, Long> after) {
            assertThat(after.keySet()).isEqualTo(before.keySet());
            Map<String, Long> delta = new LinkedHashMap<>();
            before.forEach((key, value) -> {
                long amount = after.get(key) - value;
                assertThat(amount).as(key).isNotNegative();
                delta.put(key, amount);
            });
            return delta;
        }
    }
}
