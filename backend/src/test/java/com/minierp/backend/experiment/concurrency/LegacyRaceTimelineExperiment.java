package com.minierp.backend.experiment.concurrency;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** M2LegacyApprovalRaceTest의 옛 구조(읽기 뒤 장벽, 조건 없는 갱신)를 그대로 실행하며 시간축을 남긴다. */
@Testcontainers
@EnabledIfSystemProperty(named = "concurrency.experiment", matches = "true")
class LegacyRaceTimelineExperiment {
    @Container
    static final MariaDBContainer<?> DATABASE = new MariaDBContainer<>("mariadb:10.11");

    @Test
    void measure() throws Exception {
        var plain = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(plain).target("2").load().migrate();
        var source = Timeline.trace(plain);
        var jdbc = new JdbcTemplate(source);
        jdbc.update("""
            INSERT INTO users(id,created_at,login_id,user_name,user_email,department_id,position_id,status,
                              must_change_pw,token_version,total_annual_leave,used_annual_leave,remaining_annual_leave)
            VALUES(1,'2026-01-01','race','race','race@example.test',2,1,'ACTIVE',0,0,10,0,10)
            """);
        jdbc.update("""
            INSERT INTO leave_requests(id,created_at,requester_id,app_type,start_date,end_date,used_days,app_status)
            VALUES(1,'2026-01-01',1,'ANNUAL','2026-01-05','2026-01-05',1,'PENDING')
            """);
        var pool = Executors.newFixedThreadPool(2);
        var meta = Map.<String, Object>of("database", Map.of("imageId", DATABASE.getContainerInfo().getImageId(),
                "version", jdbc.queryForObject("SELECT VERSION()", String.class),
                "tx_isolation", jdbc.queryForObject("SELECT @@global.tx_isolation", String.class)));
        try (var output = new ExperimentOutput("legacy", "LEGACY", meta)) {
            for (int trial = 1; trial <= 10; trial++) {
                jdbc.update("UPDATE leave_requests SET app_status='PENDING' WHERE id=1");
                jdbc.update("UPDATE users SET used_annual_leave=0,remaining_annual_leave=10 WHERE id=1");
                Timeline.drain();
                long[] zero = new long[1];
                var start = new CyclicBarrier(2, () -> zero[0] = System.nanoTime());
                var readBarrier = new CyclicBarrier(2);
                var first = pool.submit(approval("A", source, jdbc, start, readBarrier));
                var second = pool.submit(approval("B", source, jdbc, start, readBarrier));
                boolean a = first.get(15, TimeUnit.SECONDS);
                boolean b = second.get(15, TimeUnit.SECONDS);
                var events = Timeline.drain();
                output.events("LEGACY", trial, zero[0], events);
                var row = new LinkedHashMap<String, Object>();
                row.put("scenario", "LEGACY");
                row.put("trial", trial);
                row.put("successes", List.of(a, b).stream().filter(success -> success).count());
                row.put("remaining", jdbc.queryForObject(
                        "SELECT remaining_annual_leave FROM users WHERE id=1", BigDecimal.class));
                output.trial(row);
                assertThat(events).isNotEmpty();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static Callable<Boolean> approval(String label, javax.sql.DataSource source, JdbcTemplate jdbc,
                                              CyclicBarrier start, CyclicBarrier readBarrier) {
        return () -> {
            start.await(10, TimeUnit.SECONDS);
            return Timeline.as(label, () -> new TransactionTemplate(new DataSourceTransactionManager(source))
                    .execute(status -> {
                        String state = jdbc.queryForObject("SELECT app_status FROM leave_requests WHERE id=1",
                                String.class);
                        Timeline.mark(label, "app_read", "app_status=" + state);
                        var remaining = jdbc.queryForObject(
                                "SELECT remaining_annual_leave FROM users WHERE id=1", BigDecimal.class);
                        Timeline.mark(label, "app_read", "remaining_annual_leave=" + remaining);
                        try {
                            readBarrier.await(10, TimeUnit.SECONDS);
                        } catch (Exception ex) {
                            throw new IllegalStateException(ex);
                        }
                        Timeline.mark(label, "read_barrier_passed", "두 요청이 모두 읽은 뒤");
                        if (!"PENDING".equals(state)) {
                            return false;
                        }
                        jdbc.update("UPDATE leave_requests SET app_status='APPROVED' WHERE id=1");
                        jdbc.update("UPDATE users SET used_annual_leave=1,remaining_annual_leave=? WHERE id=1",
                                remaining.subtract(BigDecimal.ONE));
                        return true;
                    }));
        };
    }
}
