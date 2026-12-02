package com.minierp.backend.domain.demo.service;

import com.minierp.backend.domain.demo.repository.DemoSessionStore;
import com.minierp.backend.global.batch.BatchRunRecorder;
import com.minierp.backend.global.persistence.SqlStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;
import static com.minierp.backend.global.persistence.SqlStore.map;

/**
 * 만료됐거나 끝낸 시연 공간의 모든 행을 외래키 순서대로 지운다.
 * 공간마다 따로 트랜잭션을 열어, 한 공간이 실패해도 다른 공간은 지워진다. 두 번 실행해도 같은 결과다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DemoCleanupService {
    public static final String JOB = "DEMO_CLEANUP";
    private static final String USERS = "(SELECT id FROM users WHERE demo_session_id=:s)";
    private static final String DOCS = "(SELECT id FROM approval_documents WHERE drafter_id IN " + USERS + ")";
    private static final String TASKS = "(SELECT t.id FROM tasks t JOIN projects p ON p.id=t.project_id WHERE p.demo_session_id=:s)";
    private final SqlStore db;
    private final DemoSessionStore sessions;
    private final DemoLimitStore limits;
    private final BatchRunRecorder recorder;
    private final PlatformTransactionManager transactions;
    private final Clock clock;
    public record Result(int spaces, int failed) {
    }

    public Result runOnce() {
        LocalDateTime started = LocalDateTime.now(clock);
        var expired = sessions.findExpired(started);
        int done = 0;
        int failed = 0;
        for (var row : expired) {
            long id = ((Number) row.get("id")).longValue();
            try {
                new TransactionTemplate(transactions).executeWithoutResult(status -> delete(id));
                limits.release(id, (String) row.get("client_ip_hash"), false);
                done++;
            } catch (RuntimeException ex) {
                failed++;
                log.error("시연 공간 정리에 실패했습니다. sessionId={}", id, ex);
            }
        }
        if (!expired.isEmpty()) {
            recorder.record(JOB, started.toLocalDate(), failed == 0 ? "SUCCESS" : "FAILED", done, failed,
                    "만료된 시연 공간 " + done + "개 정리, 실패 " + failed + "개", started);
        }
        return new Result(done, failed);
    }

    /** 한 시연 공간의 행을 모두 지운다. 이 공간의 사용자·부서·프로젝트에 묶인 행만 대상이다. */
    public void delete(long sessionId) {
        Map<String, Object> s = map("s", sessionId);
        db.update("DELETE FROM notifications WHERE user_id IN " + USERS + " OR document_id IN " + DOCS, s);
        db.update("DELETE FROM leave_ledger WHERE user_id IN " + USERS + " OR created_by IN " + USERS
                + " OR document_id IN " + DOCS, s);
        db.update("DELETE FROM task_due_alerts WHERE user_id IN " + USERS + " OR task_id IN " + TASKS, s);
        db.update("DELETE FROM task_histories WHERE actor_id IN " + USERS + " OR task_id IN " + TASKS, s);
        db.update("DELETE FROM task_assignments WHERE user_id IN " + USERS + " OR task_id IN " + TASKS, s);
        db.update("DELETE FROM tasks WHERE id IN " + TASKS, s);
        db.update("DELETE FROM project_members WHERE user_id IN " + USERS
                + " OR project_id IN (SELECT id FROM projects WHERE demo_session_id=:s)", s);
        db.update("DELETE FROM projects WHERE demo_session_id=:s", s);
        db.update("DELETE FROM attendances WHERE user_id IN " + USERS, s);
        db.update("DELETE FROM attendance_fix_requests WHERE document_id IN " + DOCS, s);
        db.update("DELETE FROM leave_requests WHERE document_id IN " + DOCS, s);
        db.update("DELETE FROM overtime_requests WHERE document_id IN " + DOCS, s);
        db.update("DELETE FROM general_requests WHERE document_id IN " + DOCS, s);
        db.update("DELETE FROM approval_histories WHERE actor_id IN " + USERS + " OR document_id IN " + DOCS, s);
        db.update("DELETE FROM approval_lines WHERE approver_id IN " + USERS + " OR document_id IN " + DOCS, s);
        db.update("UPDATE approval_documents SET resubmitted_from_id=NULL WHERE drafter_id IN " + USERS, s);
        db.update("DELETE FROM approval_documents WHERE drafter_id IN " + USERS, s);
        db.update("UPDATE departments SET head_user_id=NULL WHERE demo_session_id=:s", s);
        db.update("DELETE FROM user_roles WHERE user_id IN " + USERS, s);
        db.update("DELETE FROM users WHERE demo_session_id=:s", s);
        // 하위 부서부터 지운다. 깊이가 정해져 있지 않아 더 지울 것이 없을 때까지 반복한다.
        while (db.update("""
            DELETE FROM departments WHERE demo_session_id=:s AND id NOT IN
              (SELECT parent_id FROM (SELECT parent_id FROM departments WHERE parent_id IS NOT NULL AND demo_session_id=:s) child)
            """, s) > 0) {
            // 계속 지운다.
        }
        db.update("DELETE FROM demo_sessions WHERE id=:s", s);
    }
}
