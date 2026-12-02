package com.minierp.backend.domain.demo.repository;

import com.minierp.backend.global.exception.ErrorCode;
import com.minierp.backend.global.persistence.SqlStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import static com.minierp.backend.global.persistence.SqlStore.map;

@Repository
@RequiredArgsConstructor
public class DemoSessionStore {
    private final SqlStore db;
    public long insert(LocalDateTime now, LocalDateTime expiresAt, String ipHash) {
        return db.insert(
                "INSERT INTO demo_sessions(created_at,expires_at,client_ip_hash,write_count) VALUES(:now,:expires,:ip,0)",
                map("now", now, "expires", expiresAt, "ip", ipHash));
    }

    public Map<String, Object> find(long id) {
        return db.one("SELECT id,created_at,expires_at,ended_at,client_ip_hash,write_count FROM demo_sessions WHERE id=:id",
                map("id", id), ErrorCode.UNAUTHORIZED);
    }

    /** 아직 쓸 수 있는 공간이면 만료 시각, 아니면 null. */
    public LocalDateTime liveExpiry(long id, LocalDateTime now) {
        var rows = db.rows("SELECT expires_at FROM demo_sessions WHERE id=:id AND ended_at IS NULL AND expires_at>:now",
                map("id", id, "now", now));
        return rows.isEmpty() ? null : (LocalDateTime) rows.get(0).get("expires_at");
    }

    public int end(long id, LocalDateTime now) {
        return db.update("UPDATE demo_sessions SET ended_at=:now WHERE id=:id AND ended_at IS NULL",
                map("id", id, "now", now));
    }

    public int updateWriteCount(long id, int count) {
        return db.update("UPDATE demo_sessions SET write_count=:count WHERE id=:id", map("id", id, "count", count));
    }

    public List<Map<String, Object>> findUsers(long id) {
        return db.rows("""
            SELECT u.id,u.token_version,CASE WHEN MAX(r.code)='LEADER' THEN 'LEADER' ELSE 'EMPLOYEE' END AS role
            FROM users u JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id
            WHERE u.demo_session_id=:id GROUP BY u.id,u.token_version ORDER BY u.id
            """, map("id", id));
    }

    /** 만료됐거나 끝낸 공간 */
    public List<Map<String, Object>> findExpired(LocalDateTime now) {
        return db.rows("SELECT id,client_ip_hash FROM demo_sessions WHERE ended_at IS NOT NULL OR expires_at<=:now ORDER BY id",
                map("now", now));
    }
}
