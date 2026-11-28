package com.minierp.backend.experiment;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.minierp.backend.domain.approval.repository.InboxRepository;
import com.minierp.backend.global.persistence.SqlStore;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Consumer;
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
    private final String documentNumberQuery;
    private final String exactDocumentNumberQuery;
    private final InboxBadgeQueries.Variant badge;
    private final boolean badgeDepth;

    InboxReadMeasurements(
            NamedParameterJdbcTemplate jdbc, ObjectMapper json, Path output, int warmups, int samples,
            String documentNumberQuery, String exactDocumentNumberQuery, Consumer<InboxRepository> configure,
            String badgeName) {
        // 배지 비교를 지정한 실행만 계획 분포와 EXPLAIN 원본을 추가로 남긴다.
        this.badgeDepth = badgeName != null;
        this.badge = InboxBadgeQueries.Variant.of(badgeDepth ? badgeName : "current");
        this.jdbc = jdbc;
        this.probe = new QueryProbe(jdbc);
        this.repository = new InboxRepository(probe);
        configure.accept(this.repository);
        this.json = json;
        this.output = output;
        this.warmups = warmups;
        this.samples = samples;
        this.documentNumberQuery = documentNumberQuery;
        this.exactDocumentNumberQuery = exactDocumentNumberQuery;
    }

    record Latency(int samples, double medianMs, double maxMs) {
        static Latency of(List<Long> nanos) {
            var sorted = nanos.stream().sorted(Comparator.naturalOrder()).toList();
            int size = sorted.size();
            double median = size % 2 == 0
                    ? (sorted.get(size / 2 - 1) / 1e6 + sorted.get(size / 2) / 1e6) / 2
                    : sorted.get(size / 2) / 1e6;
            return new Latency(size, median, sorted.get(size - 1) / 1e6);
        }
    }

    record PlanRead(String path, String table, String accessType, String key, Double rRows, Double rLoops) {
    }

    record Plan(String rawFile, String signature, String firstTable, boolean filesort, List<PlanRead> tables) {
    }

    private record SqlKey(int order, String sqlSha256) {
    }

    record SqlResult(int order, String sqlSha256, Latency latency, Long handlerReads,
                     Map<String, Long> handlerDeltas, Plan plan) {
    }

    record ReadResult(String actor, String scenario, @JsonInclude(JsonInclude.Include.NON_NULL) Long total,
                      int pageRows, Map<String, Object> badgeCounts,
                      List<Long> orderedDocumentIds, String resultSha256, String contentSha256,
                      @JsonInclude(JsonInclude.Include.NON_NULL) Boolean hasNext, long handlerReads,
                      Latency repositoryLatency, List<SqlResult> sql) {
    }

    record StabilityCall(String signature, String shapeSignature, long handlerReads, List<SqlResult> sql) {
    }

    record StabilitySample(
            int iteration, Map<String, StabilityCall> calls, List<Map<String, Object>> indexStats,
            List<Map<String, Object>> analyzeTable) {
    }

    List<ReadResult> measure() throws IOException {
        assertThat(probe.counterDelta(probe.counters(), probe.counters()).values())
                .as("SHOW SESSION STATUS 자체의 Handler_read 변화").allMatch(delta -> delta == 0);
        List<ReadResult> results = new ArrayList<>();
        for (var actor : actors().entrySet()) {
            String name = actor.getKey();
            long id = actor.getValue();
            results.add(measure(name, "badge", badgeCall(id)));
            results.add(measure(name, "done", search(id, "done", null, 0)));
            results.add(measure(name, "done-offset-1000", search(id, "done", null, 50)));
            results.add(measure(name, "todo", search(id, "todo", null, 0)));
            results.add(measure(name, "done-notebook", search(id, "done", "노트북", 0)));
            results.add(measure(name, "done-doc-no", search(id, "done", documentNumberQuery, 0)));
            results.add(measure(name, "done-doc-no-exact", search(id, "done", exactDocumentNumberQuery, 0)));
        }
        results.add(measure("employee", "mine", search(InboxExperimentData.EMPLOYEE, "mine", null, 0)));
        results.add(measure("hr", "reference", search(InboxExperimentData.HR, "reference", null, 0)));
        return results;
    }

    private Supplier<Map<String, Object>> badgeCall(long actor) {
        return () -> badge.counts(probe, repository, actor);
    }

    private Supplier<Map<String, Object>> search(long actor, String box, String keyword, int page) {
        return () -> repository.search(actor, box, null, keyword, page, 20);
    }

    private static Map<String, Long> actors() {
        Map<String, Long> actors = new LinkedHashMap<>();
        actors.put("chief", InboxExperimentData.CHIEF);
        actors.put("leader", InboxExperimentData.LEADER);
        actors.put("employee", InboxExperimentData.EMPLOYEE);
        return actors;
    }

    private ReadResult measure(String actor, String scenario, Supplier<Map<String, Object>> call) throws IOException {
        for (int i = 0; i < warmups; i++) {
            call.get();
        }
        List<Long> repositoryTimes = new ArrayList<>();
        Map<SqlKey, List<Long>> sqlTimes = new LinkedHashMap<>();
        for (int i = 0; i < samples; i++) {
            Invocation sample = probe.invoke(call, false);
            repositoryTimes.add(sample.nanos());
            for (Query query : sample.calls()) {
                sqlTimes.computeIfAbsent(query.key(), ignored -> new ArrayList<>()).add(query.nanos());
            }
        }
        Invocation diagnostic = diagnose(call);
        Map<SqlKey, SqlResult> statements = new LinkedHashMap<>();
        for (SqlResult sql : diagnosticSql(diagnostic, actor + "-" + scenario)) {
            var key = new SqlKey(sql.order(), sql.sqlSha256());
            var times = sqlTimes.remove(key);
            statements.put(key, new SqlResult(sql.order(), sql.sqlSha256(),
                    times == null ? null : Latency.of(times), sql.handlerReads(), sql.handlerDeltas(), sql.plan()));
        }
        // A statement can occur during timed calls and be absent on the separate diagnostic call.
        sqlTimes.forEach((key, times) -> statements.put(key, new SqlResult(
                key.order(), key.sqlSha256(), Latency.of(times), null, Map.of(), null)));
        var ordered = statements.values().stream()
                .sorted(Comparator.comparingInt(SqlResult::order).thenComparing(SqlResult::sqlSha256)).toList();
        Map<String, Object> returned = diagnostic.value();
        boolean badge = scenario.equals("badge");
        @SuppressWarnings("unchecked")
        var documents = badge ? List.<Map<String, Object>>of()
                : (List<Map<String, Object>>) returned.get("content");
        var ids = documents.stream().map(document -> number(document, "id")).toList();
        assertThat(ids).hasSizeLessThanOrEqualTo(20).doesNotHaveDuplicates();
        byte[] result = json.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .writeValueAsBytes(returned);
        Long total = returned.get("total") instanceof Number count ? count.longValue() : null;
        return new ReadResult(actor, scenario, total, ids.size(),
                badge ? returned : Map.of(), ids, sha256(result),
                badge ? null : sha256(json.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                        .writeValueAsBytes(List.of(documents, returned.get("lines")))),
                (Boolean) returned.get("hasNext"), diagnostic.handlerReads(),
                Latency.of(repositoryTimes), ordered);
    }

    private Invocation diagnose(Supplier<Map<String, Object>> call) {
        long sessionBefore = connectionId();
        Invocation diagnostic = probe.invoke(call, true);
        assertThat(connectionId()).as("계측 세션 유지").isEqualTo(sessionBefore);
        return diagnostic;
    }

    private List<SqlResult> diagnosticSql(Invocation diagnostic, String filenamePrefix) throws IOException {
        List<SqlResult> result = new ArrayList<>();
        for (Query query : diagnostic.calls()) {
            var key = query.key();
            String filename = filenamePrefix + "-sql" + key.order() + "-" + key.sqlSha256().substring(0, 12);
            var plan = plan(query, filename + ".json");
            if (badgeDepth && filenamePrefix.endsWith("-badge")) {
                Files.writeString(output.resolve(filename + ".explain.json"),
                        jdbc.queryForObject("EXPLAIN FORMAT=JSON " + query.sql(), query.bindings(), String.class));
            }
            result.add(new SqlResult(key.order(), key.sqlSha256(), null,
                    sum(query.handlerDeltas()), query.handlerDeltas(), plan));
        }
        return result;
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
        Map<String, Supplier<Map<String, Object>>> scenarios = new LinkedHashMap<>();
        scenarios.put("chief-done", search(InboxExperimentData.CHIEF, "done", null, 0));
        scenarios.put("leader-done", search(InboxExperimentData.LEADER, "done", null, 0));
        scenarios.put("chief-done-notebook", search(InboxExperimentData.CHIEF, "done", "노트북", 0));
        scenarios.put("leader-done-notebook", search(InboxExperimentData.LEADER, "done", "노트북", 0));
        scenarios.put("chief-done-doc-no", search(InboxExperimentData.CHIEF, "done", documentNumberQuery, 0));
        scenarios.put("leader-done-doc-no", search(InboxExperimentData.LEADER, "done", documentNumberQuery, 0));
        scenarios.put("chief-done-doc-no-exact", search(InboxExperimentData.CHIEF, "done", exactDocumentNumberQuery, 0));
        scenarios.put("leader-done-doc-no-exact", search(InboxExperimentData.LEADER, "done", exactDocumentNumberQuery, 0));
        scenarios.put("hr-reference", search(InboxExperimentData.HR, "reference", null, 0));
        if (badgeDepth) {
            actors().forEach((name, id) -> scenarios.put(name + "-badge", badgeCall(id)));
        }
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
            Map<String, StabilityCall> calls = new LinkedHashMap<>();
            for (var scenario : scenarios.entrySet()) {
                var diagnostic = diagnose(scenario.getValue());
                var sql = diagnosticSql(diagnostic, "stability-" + iteration + "-" + scenario.getKey());
                String signature = String.join("\n", sql.stream()
                        .map(row -> row.order() + ":" + row.sqlSha256() + ":" + row.plan().signature()).toList());
                calls.put(scenario.getKey(),
                        new StabilityCall(sha256(signature.getBytes(StandardCharsets.UTF_8)),
                                sha256(String.join("\n", sql.stream().map(row -> row.plan().signature()).toList())
                                        .getBytes(StandardCharsets.UTF_8)), diagnostic.handlerReads(), sql));
            }
            result.add(new StabilitySample(iteration, calls, stats, analyze));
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
        String signature = String.join(" > ", tables.stream()
                .map(node -> node.path() + "=" + node.table() + ":" + node.accessType() + ":" + node.key()).toList());
        return new Plan(filename, signature, first, !tree.findValues("filesort").isEmpty(), tables);
    }

    private static void collectPlanReads(JsonNode node, String path, List<PlanRead> tables) {
        if (node.isObject()) {
            if (node.has("table_name")) {
                tables.add(new PlanRead(path, node.get("table_name").asText(), node.path("access_type").asText(null),
                        node.path("key").asText(null),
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

    private static long sum(Map<String, Long> counters) {
        return counters.values().stream().mapToLong(Long::longValue).sum();
    }

    static String sha256(byte[] input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private record Query(int order, String sql, Map<String, ?> bindings, long nanos, Map<String, Long> handlerDeltas) {
        SqlKey key() {
            return new SqlKey(order, sha256(sql.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private record Invocation(long nanos, List<Query> calls, Map<String, Object> value, long handlerReads) {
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
                var before = diagnostic ? counters() : Map.<String, Long>of();
                long start = diagnostic ? 0 : System.nanoTime();
                var value = call.get();
                long elapsed = diagnostic ? 0 : System.nanoTime() - start;
                long reads = diagnostic ? sum(counterDelta(before, counters())) : 0;
                return new Invocation(elapsed, List.copyOf(calls), value, reads);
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
            long start = diagnostic ? 0 : System.nanoTime();
            T value = operation.get();
            long elapsed = diagnostic ? 0 : System.nanoTime() - start;
            var delta = diagnostic ? counterDelta(before, counters()) : Map.<String, Long>of();
            calls.add(new Query(calls.size() + 1, sql, new LinkedHashMap<>(bindings), elapsed, delta));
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
