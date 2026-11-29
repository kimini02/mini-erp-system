package com.minierp.backend.integration;

import com.minierp.backend.support.JdbcProbe;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 잠금 대기 초과(1205)를 짧은 대기 제한(1초)으로 만들고, 쓰기 한 건 뒤에 실패한 요청이 409를 받고 그 쓰기까지 롤백되는지
 * 확인한다. 요청은 MockMvc로 보낸다(서버 포트 없음).
 * <p>
 * 2단계 문서의 1단계 승인은 자기 결재 줄을 갱신한 뒤 다음 결재자 쪽 쓰기(다음 줄 갱신·알림)에서 다음 결재자 행의
 * 공유 잠금이 필요하다. 테스트 연결이 그 행을 잡아 두면 첫 쓰기 뒤에 대기 초과가 난다.
 */
@Import(JdbcProbe.Configuration.class)
@TestPropertySource(properties = "spring.datasource.hikari.connection-init-sql=SET SESSION innodb_lock_wait_timeout=1")
class LockConflictWaitTimeoutTest extends LockConflictTestSupport {
    @Test
    void lockWaitTimeoutAfterAWriteAnswersConflictAndRollsBackThatWrite() throws Exception {
        assertThat(jdbc.queryForObject("SELECT @@SESSION.innodb_lock_wait_timeout", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT @@GLOBAL.innodb_rollback_on_timeout", Integer.class))
                .as("DB는 실패한 문장만 되돌린다. 앞선 쓰기는 애플리케이션 롤백으로만 사라진다").isZero();
        var drafter = person("timeout-drafter");
        var first = person("timeout-first");
        var second = person("timeout-second");
        long document = submittedGeneral(drafter, first, second);
        var before = rows(document);
        handlerLog.list.clear();

        List<String> writes = new CopyOnWriteArrayList<>();
        try (var holder = DriverManager.getConnection(DATABASE.getJdbcUrl(), "root", DATABASE.getPassword())) {
            holder.setAutoCommit(false);
            try (var lock = holder.prepareStatement("SELECT id FROM users WHERE id=? FOR UPDATE")) {
                lock.setLong(1, second.user().getId());
                lock.executeQuery().close();
            }
            try (var hook = JdbcProbe.observe(new JdbcProbe.Observer() {
                @Override
                public void after(Statement statement, String sql) throws Exception {
                    if (sql.startsWith("update approval_lines set status=?,acted_at")) {
                        writes.add("line_action_update rows=" + statement.getUpdateCount());
                    }
                }
            })) {
                postAs(path(document, "approve"), first.token(), null)
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.success").value(false))
                        .andExpect(jsonPath("$.error.code").value("LOCK_CONFLICT"))
                        .andExpect(jsonPath("$.error.message").value(CONFLICT_MESSAGE));
            }
            holder.rollback();
        }

        assertThat(writes).as("대기 초과 전에 끝난 쓰기").containsExactly("line_action_update rows=1");
        assertThat(rows(document)).as("앞선 쓰기까지 처리 전과 같다").isEqualTo(before);
        assertThat(warnings()).singleElement().extracting(event -> event.getFormattedMessage())
                .isEqualTo("Lock conflict answered with 409 mariadbError=1205 method=POST path=" + APPROVE_PATTERN);
        assertThat(errors()).isEmpty();

        // 잠금이 풀리면 같은 요청이 처리된다.
        postAs(path(document, "approve"), first.token(), null).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT status FROM approval_lines WHERE document_id=? AND approver_id=?",
                String.class, document, second.user().getId())).isEqualTo("PENDING");
    }
}
