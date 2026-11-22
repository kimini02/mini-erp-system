package com.minierp.backend.experiment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minierp.backend.BackendApplication;
import com.minierp.backend.domain.approval.dto.DocumentRequest;
import com.minierp.backend.domain.approval.service.ApprovalLineResolver;
import com.minierp.backend.domain.approval.service.DocumentService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.testcontainers.containers.MariaDBContainer;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import static com.minierp.backend.experiment.InboxReadMeasurements.Latency;
import static com.minierp.backend.global.persistence.SqlStore.number;
import static org.assertj.core.api.Assertions.assertThat;

/** Supply both the explicit Surefire selector and the opt-in property. */
@Tag("approval-inbox-experiment")
@EnabledIfSystemProperty(named = "inbox.experiment", matches = "true")
class ApprovalInboxExperiment {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final long BUFFER_BYTES = 512L * 1024 * 1024;
    private static final String COLLATION = "utf8mb4_unicode_ci";

    record Settings(List<Integer> years, int teams, int teamSize, long seed, String seoulReference,
                    int warmups, int samples, int stabilityRuns, int writeSamples) {
        static Settings read() {
            var years = Arrays.stream(System.getProperty("inbox.years", "1,3,5").split(","))
                    .map(String::trim).map(Integer::parseInt).toList();
            int teams = positive("inbox.teams", 10);
            int size = positive("inbox.teamSize", 30);
            assertThat(years).isNotEmpty().doesNotHaveDuplicates().allMatch(year -> year > 0);
            assertThat(size).as("팀장·인사 담당·일반 사원").isGreaterThanOrEqualTo(3);
            return new Settings(years, teams, size, Long.getLong("inbox.seed", 42L),
                    LocalDateTime.parse(System.getProperty("inbox.reference", "2026-11-22T09:00:00")).toString(),
                    positive("inbox.warmups", 3), positive("inbox.samples", 15),
                    positive("inbox.stabilityRuns", 12), positive("inbox.writeSamples", 15));
        }

        private static int positive(String property, int defaultValue) {
            int value = Integer.parseInt(System.getProperty(property, Integer.toString(defaultValue)));
            assertThat(value).as(property).isPositive();
            return value;
        }
    }

    record WriteResult(Latency submit, Latency approveFirst, Latency approveFinal) {
    }

    record Period(int years, Map<String, Object> database, InboxExperimentData.Dataset dataset,
                  List<InboxReadMeasurements.ReadResult> reads,
                  List<InboxReadMeasurements.StabilitySample> stability, WriteResult writes) {
    }

    record Run(String startedUtc, String commit, Map<String, Object> host, Settings settings, List<Period> periods) {
    }

    @Test
    void measureCurrentInbox() throws Exception {
        Settings settings = Settings.read();
        String revision = revision();
        Instant started = Instant.now();
        String timestamp = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmssSSS'Z'")
                .withZone(ZoneOffset.UTC).format(started);
        Path output = Path.of("target", "experiments", "approval-inbox", timestamp + "-" + revision.substring(0, 12));
        Files.createDirectories(output.getParent());
        Files.createDirectory(output);
        var host = host();
        List<Period> periods = new ArrayList<>();
        for (int years : settings.years()) {
            Path plans = Files.createDirectory(output.resolve(years + "y"));
            periods.add(measurePeriod(years, settings, plans));
        }
        var run = new Run(started.toString(), revision, host, settings, periods);
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(output.resolve("results.json").toFile(), run);
        Files.writeString(output.resolve("summary.md"), InboxExperimentSummary.render(run));
        System.out.println("INBOX_EXPERIMENT_RESULTS " + output.toAbsolutePath());
    }

    private Period measurePeriod(int years, Settings settings, Path output) throws Exception {
        try (var database = new MariaDBContainer<>("mariadb:10.11").withDatabaseName("inbox_experiment")
                .withCommand("--innodb-buffer-pool-size=512M", "--character-set-server=utf8mb4",
                        "--collation-server=" + COLLATION)) {
            database.start();
            try (var context = new SpringApplicationBuilder(BackendApplication.class, ExperimentClock.class)
                    .profiles("mariadb")
                    .initializers(application -> TestPropertyValues.of(
                            "server.port=-1",
                            "spring.autoconfigure.exclude=" + UserDetailsServiceAutoConfiguration.class.getName(),
                            "spring.datasource.url=" + database.getJdbcUrl(),
                            "spring.datasource.username=root",
                            "spring.datasource.password=" + database.getPassword(),
                            "spring.datasource.driver-class-name=" + database.getDriverClassName(),
                            "spring.flyway.url=" + database.getJdbcUrl(),
                            "spring.flyway.user=root",
                            "spring.flyway.password=" + database.getPassword(),
                            "spring.data.redis.url=redis://127.0.0.1:1",
                            "app.batches.enabled=false", "app.mail.enabled=false",
                            "INITIAL_ADMIN_LOGIN_ID=", "INITIAL_ADMIN_NAME=",
                            "INITIAL_ADMIN_EMAIL=", "INITIAL_ADMIN_PASSWORD=",
                            "inbox.fixture.reference=" + settings.seoulReference()
                    ).applyTo(application))
                    .run()) {
                var dataSource = context.getBean(DataSource.class);
                var jdbc = new JdbcTemplate(dataSource);
                var metadata = jdbc.queryForMap("""
                        SELECT VERSION() AS version, @@innodb_buffer_pool_size AS buffer_pool_bytes,
                               @@collation_server AS server_collation, @@collation_database AS database_collation,
                               @@character_set_server AS charset, @@innodb_stats_persistent AS persistent_stats,
                               @@innodb_stats_persistent_sample_pages AS persistent_sample_pages
                        """);
                assertThat(metadata.get("version").toString()).startsWith("10.11.");
                assertThat(number(metadata, "buffer_pool_bytes")).isEqualTo(BUFFER_BYTES);
                assertThat(metadata.get("server_collation")).isEqualTo(COLLATION);
                assertThat(metadata.get("database_collation")).isEqualTo(COLLATION);
                var fixture = new InboxExperimentData(jdbc, context.getBean(ApprovalLineResolver.class),
                        settings.teams(), settings.teamSize(), settings.seed(),
                        LocalDateTime.parse(settings.seoulReference()));
                var dataset = fixture.load(years);
                System.out.printf("INBOX_EXPERIMENT_DATA years=%d employees=%d documents=%d lines=%d%n",
                        years, dataset.employees(), dataset.documents(), dataset.lines());
                var json = context.getBean(ObjectMapper.class);
                List<InboxReadMeasurements.ReadResult> reads;
                List<InboxReadMeasurements.StabilitySample> stability;
                // The same physical connection serves repository SQL and both counter snapshots.
                try (var connection = dataSource.getConnection()) {
                    var session = new SingleConnectionDataSource(connection, true);
                    var measure = new InboxReadMeasurements(new NamedParameterJdbcTemplate(session), json, output,
                            settings.warmups(), settings.samples());
                    measure.analyzeTables();
                    reads = measure.measure();
                    stability = measure.stability(settings.stabilityRuns());
                }
                var writes = measureWrites(context.getBean(DocumentService.class), json, settings);
                return new Period(years, metadata, dataset, reads, stability, writes);
            }
        }
    }

    private static WriteResult measureWrites(DocumentService documents, ObjectMapper json, Settings settings) {
        var request = new DocumentRequest("GENERAL", "쓰기 측정 품의", json.createObjectNode()
                .put("content", "결재함 실험 쓰기 기준선"), null);
        List<Long> submissions = new ArrayList<>();
        List<Long> firstApprovals = new ArrayList<>();
        List<Long> finalApprovals = new ArrayList<>();
        for (int sample = -settings.warmups(); sample < settings.writeSamples(); sample++) {
            long id = asActor(InboxExperimentData.EMPLOYEE, () -> documents.createDocument(request)).id();
            boolean keep = sample >= 0;
            var submitted = asActor(InboxExperimentData.EMPLOYEE,
                    () -> time(() -> documents.submitDocument(id), submissions, keep));
            assertThat(submitted.status()).isEqualTo("IN_PROGRESS");
            var first = asActor(InboxExperimentData.LEADER,
                    () -> time(() -> documents.decideDocument(id, true, null), firstApprovals, keep));
            assertThat(first.status()).isEqualTo("IN_PROGRESS");
            var last = asActor(InboxExperimentData.CHIEF,
                    () -> time(() -> documents.decideDocument(id, true, null), finalApprovals, keep));
            assertThat(last.status()).isEqualTo("APPROVED");
        }
        return new WriteResult(Latency.of(submissions), Latency.of(firstApprovals), Latency.of(finalApprovals));
    }

    private static <T> T time(Supplier<T> call, List<Long> timings, boolean keep) {
        long start = System.nanoTime();
        T value = call.get();
        long elapsed = System.nanoTime() - start;
        if (keep) {
            timings.add(elapsed);
        }
        return value;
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

    private static String revision() throws IOException, InterruptedException {
        String value = System.getProperty("inbox.revision");
        if (value == null) {
            value = command("git", "rev-parse", "HEAD");
        }
        assertThat(value).as("Git SHA 또는 archive 실행의 -Dinbox.revision").matches("[a-f0-9]{40}");
        return value;
    }

    private static Map<String, Object> host() throws IOException, InterruptedException {
        var host = new LinkedHashMap<String, Object>();
        String os = System.getProperty("os.name");
        host.put("os", os + " " + System.getProperty("os.version"));
        host.put("architecture", System.getProperty("os.arch"));
        host.put("availableProcessors", Runtime.getRuntime().availableProcessors());
        String cpu = os.toLowerCase(Locale.ROOT).contains("mac") ? command("sysctl", "-n", "machdep.cpu.brand_string")
                : Files.exists(Path.of("/proc/cpuinfo")) ? Files.readAllLines(Path.of("/proc/cpuinfo")).stream()
                    .filter(line -> line.startsWith("model name") || line.startsWith("Hardware"))
                    .findFirst().map(line -> line.substring(line.indexOf(':') + 1).trim()).orElse(null)
                : null;
        host.put("cpu", cpu);
        host.put("jvm", System.getProperty("java.vendor") + " / " + System.getProperty("java.runtime.version"));
        host.put("timezone", ZoneId.systemDefault().getId());
        return host;
    }

    private static String command(String... args) throws IOException, InterruptedException {
        var process = new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        String value = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        return process.waitFor() == 0 ? value : null;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ExperimentClock {
        @Bean
        @Primary
        Clock inboxClock(@Value("${inbox.fixture.reference}") String reference) {
            return Clock.fixed(LocalDateTime.parse(reference).atZone(SEOUL).toInstant(), SEOUL);
        }
    }
}
