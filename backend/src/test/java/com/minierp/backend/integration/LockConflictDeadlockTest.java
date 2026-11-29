package com.minierp.backend.integration;

import com.minierp.backend.support.JdbcProbe;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;

import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 교차 승인 교착(1213)을 결정적으로 만들고 진 요청의 응답과 롤백을 확인한다. 요청은 MockMvc로 보낸다(서버 포트 없음).
 * <p>
 * A는 B를, B는 A를 결재자로 지정해 올린 문서를 서로 승인한다. 승인은 기안자 행 → 문서 행 순서로 잠그므로, 테스트
 * 연결이 두 문서 행을 잡아 두면 두 요청은 각자 상대 기안자 행을 잡은 채 문서 행에서 기다린다. 놓아 주면 둘 다 자기
 * (결재자) 행의 공유 잠금(외래 키 확인)을 기다려 교착이 난다. 현재 스키마에서는 결재 줄 상태 갱신에서 난다.
 */
@Import(JdbcProbe.Configuration.class)
class LockConflictDeadlockTest extends LockConflictTestSupport {
    /** 리팩토링 안전망이 호출 수에서 빼는 진단 폴링문과 같은 문장(M4DeterministicLockTest와 같음). */
    private static final String LOCK_WAITS = "SELECT COUNT(*) FROM information_schema.INNODB_LOCK_WAITS w JOIN "
            + "information_schema.INNODB_TRX t ON t.trx_id=w.requesting_trx_id WHERE t.trx_mysql_thread_id=?";

    @Test
    void crossApprovalDeadlockLoserGetsConflictAndLeavesNoChange() throws Exception {
        var a = person("cross-a");
        var b = person("cross-b");
        long ofA = submittedGeneral(a, b);
        long ofB = submittedGeneral(b, a);
        var before = List.of(rows(ofA), rows(ofB));
        handlerLog.list.clear();

        var monitor = monitor();
        var pool = Executors.newFixedThreadPool(2);
        var reached = new CountDownLatch(2);
        var connections = List.of(new AtomicLong(), new AtomicLong());
        List<MockHttpServletResponse> responses = new ArrayList<>();
        try (var holder = DriverManager.getConnection(DATABASE.getJdbcUrl(), "root", DATABASE.getPassword())) {
            holder.setAutoCommit(false);
            try (var lock = holder.createStatement()) {
                lock.executeQuery("SELECT id FROM approval_documents WHERE id IN (" + ofA + "," + ofB + ") FOR UPDATE")
                        .close();
            }
            Future<MockHttpServletResponse> first = pool.submit(() -> approve(ofA, b.token(), connections.get(0),
                    reached));
            Future<MockHttpServletResponse> second = pool.submit(() -> approve(ofB, a.token(), connections.get(1),
                    reached));
            assertThat(reached.await(15, TimeUnit.SECONDS)).as("두 승인이 기안자 행을 잡고 문서 행 잠금 문장에 도달")
                    .isTrue();
            awaitLockWait(monitor, connections);
            holder.rollback();
            responses.add(first.get(30, TimeUnit.SECONDS));
            responses.add(second.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(200, 409);
        int loser = responses.get(0).getStatus() == 409 ? 0 : 1;
        var body = mapper.readTree(responses.get(loser).getContentAsString());
        assertThat(body.path("success").asBoolean(true)).isFalse();
        assertThat(body.path("error").path("code").asText()).isEqualTo("LOCK_CONFLICT");
        assertThat(body.path("error").path("message").asText()).isEqualTo(CONFLICT_MESSAGE);

        long loserDocument = loser == 0 ? ofA : ofB;
        long winnerDocument = loser == 0 ? ofB : ofA;
        assertThat(rows(loserDocument)).as("진 요청의 문서는 처리 전과 같다").isEqualTo(before.get(loser));
        assertThat(jdbc.queryForObject("SELECT status FROM approval_documents WHERE id=?", String.class,
                winnerDocument)).isEqualTo("APPROVED");

        assertThat(warnings()).singleElement().extracting(event -> event.getFormattedMessage())
                .isEqualTo("Lock conflict answered with 409 mariadbError=1213 method=POST path=" + APPROVE_PATTERN);
        assertThat(errors()).isEmpty();
        System.out.printf("LOCK_CONFLICT_DEADLOCK statuses=%s loser=%s%n",
                responses.stream().map(MockHttpServletResponse::getStatus).sorted(Comparator.naturalOrder()).toList(),
                loser == 0 ? "approve-of-A" : "approve-of-B");
    }

    /** 요청 스레드에서 승인을 보낸다. 문서 행 잠금 문장 직전에 그 연결의 ID를 남긴다. */
    private MockHttpServletResponse approve(long document, String token, AtomicLong connection, CountDownLatch reached)
            throws Exception {
        try (var hook = JdbcProbe.observe(new JdbcProbe.Observer() {
            @Override
            public void before(Statement statement, String sql) throws Exception {
                if (sql.startsWith("select id from approval_documents") && sql.contains("for update")) {
                    try (var query = statement.getConnection().createStatement();
                         var result = query.executeQuery("SELECT CONNECTION_ID()")) {
                        result.next();
                        connection.set(result.getLong(1));
                    }
                    reached.countDown();
                }
            }
        })) {
            return postAs(path(document, "approve"), token, null).andReturn().getResponse();
        }
    }

    /** 두 연결이 모두 DB에서 잠금을 기다리는지 확인한다. 아니면 원인을 볼 수 있게 트랜잭션·연결 상태를 남긴다. */
    private static void awaitLockWait(JdbcTemplate monitor, List<AtomicLong> connections) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < deadline) {
            boolean all = true;
            for (var connection : connections) {
                all &= monitor.queryForObject(LOCK_WAITS, Long.class, connection.get()) > 0;
            }
            if (all) {
                return;
            }
            Thread.sleep(10);
        }
        var transactions = monitor.queryForList(
                "SELECT trx_mysql_thread_id,trx_state,trx_query FROM information_schema.INNODB_TRX");
        var sessions = monitor.queryForList(
                "SELECT ID,COMMAND,STATE,INFO FROM information_schema.PROCESSLIST WHERE ID IN (?,?)",
                connections.get(0).get(), connections.get(1).get());
        throw new AssertionError("두 승인이 문서 행에서 기다리지 않았다. connections=" + connections + " trx="
                + transactions + " sessions=" + sessions);
    }
}
