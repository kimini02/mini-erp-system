package com.minierp.backend.experiment;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minierp.backend.BackendApplication;
import com.minierp.backend.domain.approval.service.ApprovalLineResolver;
import com.minierp.backend.domain.approval.service.DocumentService;
import com.minierp.backend.support.JdbcProbe;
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
                    int warmups, int samples, int stabilityRuns, int writeSamples, int months, boolean slice,
                    @JsonInclude(JsonInclude.Include.NON_NULL) String badge, List<String> ddl, boolean bulkWrites,
                    int bulkDocuments, int bulkRounds, boolean dumpOnly) {
        static Settings read() {
            var years = Arrays.stream(System.getProperty("inbox.years", "1,3,5").split(","))
                    .map(String::trim).map(Integer::parseInt).toList();
            int teams = positive("inbox.teams", 10);
            int size = positive("inbox.teamSize", 30);
            assertThat(years).isNotEmpty().doesNotHaveDuplicates().allMatch(year -> year > 0);
            assertThat(size).as("팀장·인사 담당·일반 사원").isGreaterThanOrEqualTo(3);
            int months = Integer.parseInt(System.getProperty("inbox.months", "0"));
            assertThat(months).isIn(0, 6, 12);
            String badge = System.getProperty("inbox.badge");
            if (badge != null) {
                InboxBadgeQueries.Variant.of(badge);
            }
            var ddl = Arrays.stream(System.getProperty("inbox.ddl", "").split(";"))
                    .map(String::strip).filter(statement -> !statement.isEmpty()).toList();
            return new Settings(years, teams, size, Long.getLong("inbox.seed", 42L),
                    LocalDateTime.parse(System.getProperty("inbox.reference", "2026-11-22T09:00:00")).toString(),
                    positive("inbox.warmups", 3), positive("inbox.samples", 15),
                    positive("inbox.stabilityRuns", 12), positive("inbox.writeSamples", 15), months,
                    Boolean.getBoolean("inbox.slice"), badge, ddl, Boolean.getBoolean("inbox.bulkWrites"),
                    positive("inbox.bulkDocuments", 1500), positive("inbox.bulkRounds", 10),
                    Boolean.getBoolean("inbox.dumpOnly"));
        }

        private static int positive(String property, int defaultValue) {
            int value = Integer.parseInt(System.getProperty(property, Integer.toString(defaultValue)));
            assertThat(value).as(property).isPositive();
            return value;
        }
    }

    record Period(int years, Map<String, Object> database, InboxExperimentData.Dataset dataset,
                  String documentNumberQuery, String exactDocumentNumberQuery,
                  List<InboxReadMeasurements.ReadResult> reads,
                  List<InboxReadMeasurements.StabilitySample> stability, InboxWriteMeasurements.Result writes,
                  @JsonInclude(JsonInclude.Include.NON_NULL) Depth depth) {
    }

    record AppliedDdl(String statement, double millis) {
    }

    record Depth(List<AppliedDdl> ddl, List<Map<String, Object>> indexPages, List<Map<String, Object>> tableBytes,
                 InboxBadgeEquivalence.Result equivalence,
                 @JsonInclude(JsonInclude.Include.NON_NULL) InboxBulkWriteMeasurements.Result bulkWrites) {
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
            var period = measurePeriod(years, settings, plans);
            if (period != null) {
                periods.add(period);
            }
        }
        if (settings.dumpOnly()) {
            System.out.println("INBOX_EXPERIMENT_DUMP " + output.toAbsolutePath());
            return;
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
            try (var context = new SpringApplicationBuilder(BackendApplication.class, ExperimentClock.class, JdbcProbe.Configuration.class)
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
                            "inbox.fixture.reference=" + settings.seoulReference(),
                            "app.inbox.default-months=" + settings.months(),
                            "app.inbox.slice=" + settings.slice()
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
                metadata.put("imageId", database.getContainerInfo().getImageId());
                assertThat(metadata.get("version").toString()).startsWith("10.11.");
                assertThat(number(metadata, "buffer_pool_bytes")).isEqualTo(BUFFER_BYTES);
                assertThat(metadata.get("server_collation")).isEqualTo(COLLATION);
                assertThat(metadata.get("database_collation")).isEqualTo(COLLATION);
                var fixture = new InboxExperimentData(jdbc, context.getBean(ApprovalLineResolver.class),
                        settings.teams(), settings.teamSize(), settings.seed(),
                        LocalDateTime.parse(settings.seoulReference()));
                var dataset = fixture.load(years);
                List<AppliedDdl> ddl = new ArrayList<>();
                for (String statement : settings.ddl()) {
                    long start = System.nanoTime();
                    jdbc.execute(statement);
                    ddl.add(new AppliedDdl(statement, (System.nanoTime() - start) / 1e6));
                }
                if (settings.dumpOnly()) {
                    dump(database, jdbc, output.resolve("inbox.sql"));
                    return null;
                }
                String exactDocumentNumberQuery = documentNumber(jdbc);
                String documentNumberQuery = exactDocumentNumberQuery.substring(0, exactDocumentNumberQuery.length() - 1);
                System.out.printf("INBOX_EXPERIMENT_DATA years=%d employees=%d documents=%d lines=%d%n",
                        years, dataset.employees(), dataset.documents(), dataset.lines());
                var json = context.getBean(ObjectMapper.class);
                List<InboxReadMeasurements.ReadResult> reads;
                List<InboxReadMeasurements.StabilitySample> stability;
                List<Map<String, Object>> indexPages;
                List<Map<String, Object>> tableBytes;
                // The same physical connection serves repository SQL and both counter snapshots.
                try (var connection = dataSource.getConnection()) {
                    var session = new SingleConnectionDataSource(connection, true);
                    var measure = new InboxReadMeasurements(new NamedParameterJdbcTemplate(session), json, output,
                            settings.warmups(), settings.samples(), documentNumberQuery, exactDocumentNumberQuery,
                            context.getAutowireCapableBeanFactory()::autowireBean, settings.badge());
                    measure.analyzeTables();
                    indexPages = indexPages(jdbc);
                    tableBytes = tableBytes(jdbc);
                    reads = measure.measure();
                    stability = measure.stability(settings.stabilityRuns());
                }
                Depth depth = null;
                if (settings.badge() != null) {
                    var equivalence = InboxBadgeEquivalence.verify(dataSource,
                            InboxBadgeQueries.Variant.of(settings.badge()),
                            context.getAutowireCapableBeanFactory()::autowireBean);
                    var bulkWrites = settings.bulkWrites() ? InboxBulkWriteMeasurements.measure(dataSource,
                            settings.bulkDocuments(), settings.bulkRounds(),
                            LocalDateTime.parse(settings.seoulReference())) : null;
                    depth = new Depth(ddl, indexPages, tableBytes, equivalence, bulkWrites);
                }
                var writes = new InboxWriteMeasurements(jdbc, context.getBean(DocumentService.class), json)
                        .measure(settings.warmups(), settings.writeSamples());
                return new Period(years, metadata, dataset, documentNumberQuery, exactDocumentNumberQuery,
                        reads, stability, writes, depth);
            }
        }
    }

    private static List<Map<String, Object>> indexPages(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                SELECT table_name,index_name,stat_value AS pages,stat_value*@@innodb_page_size AS bytes
                FROM mysql.innodb_index_stats WHERE database_name=DATABASE() AND stat_name='size'
                  AND table_name IN ('approval_documents','approval_lines') ORDER BY table_name,index_name
                """);
    }

    private static List<Map<String, Object>> tableBytes(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                SELECT TABLE_NAME AS table_name,DATA_LENGTH AS data_bytes,INDEX_LENGTH AS index_bytes
                FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
                  AND TABLE_NAME IN ('approval_documents','approval_lines') ORDER BY TABLE_NAME
                """);
    }

    /** 직접 확인할 수 있게 적재한 합성 데이터를 SQL 파일로 꺼낸다. 비밀번호는 컨테이너 안에서만 읽는다. */
    private static void dump(MariaDBContainer<?> database, JdbcTemplate jdbc, Path target) throws Exception {
        jdbc.queryForList("ANALYZE TABLE approval_documents,approval_lines,approval_forms,users,positions,departments");
        var result = database.execInContainer("sh", "-c",
                "MYSQL_PWD=\"${MARIADB_ROOT_PASSWORD:-$MYSQL_ROOT_PASSWORD}\" mariadb-dump -uroot "
                        + "--single-transaction --databases inbox_experiment --result-file=/tmp/inbox.sql");
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        database.copyFileFromContainer("/tmp/inbox.sql", target.toString());
    }

    private static String documentNumber(JdbcTemplate jdbc) {
        // Prefer a finished document from the measured leader's team so both approvers have a hit.
        String number = jdbc.queryForObject("""
                SELECT doc_no FROM approval_documents WHERE doc_no IS NOT NULL
                ORDER BY (status IN ('APPROVED','REJECTED')) DESC, (drafter_id=?) DESC, id DESC LIMIT 1
                """, String.class, InboxExperimentData.EMPLOYEE);
        assertThat(number).hasSizeGreaterThan(1);
        return number;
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
