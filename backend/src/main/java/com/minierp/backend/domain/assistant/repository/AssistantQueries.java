package com.minierp.backend.domain.assistant.repository;

import com.minierp.backend.domain.assistant.AssistantEnabled;
import com.minierp.backend.global.persistence.SqlStore;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import static com.minierp.backend.global.persistence.SqlStore.map;

/**
 * AI 비서 전용 읽기 조회. 읽기 전용이고, Claude에게 나가는 칸만 고른다(사유·이메일·연락처·내부 사용자 ID 제외).
 */
@AssistantEnabled
@Repository
@RequiredArgsConstructor
public class AssistantQueries {
    private final SqlStore db;

    /**
     * 기간(from~to, 양 끝 포함)에 걸친 승인된 휴가 중 <b>질문한 사람과 같은 부서</b> 사원의 것. 결재 중·반려·회수·임시 저장은 제외한다.
     *
     * <p>범위는 홈 '팀 주간'(HomeQueries.teamWeek)과 같게 맞춘 것이다: 질문자의 users.department_id 한 곳과 같은 부서(하위 부서·본부 합산 없음).
     * 화면은 결재 중(IN_PROGRESS) 휴가도 보여 주지만 이 조회는 승인된 것만이라 화면보다 좁다. 부서가 같으면 운영/시연 공간도 같으므로 공간 조건은 따로 두지 않는다.
     * CalendarService.getCalendarEvents(전사)는 특근 사유를 제목에 붙이고 호출처도 없어 쓰지 않고 새로 만들었다.
     * 행 수는 limit까지만 읽고, 전체 건수는 따로 센다(같은 읽기 트랜잭션 안에서).
     */
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public LeaveRows findApprovedLeaves(long asker, LocalDate from, LocalDate to, int limit) {
        String where = """
            FROM leave_requests l JOIN approval_documents d ON d.id=l.document_id JOIN users u ON u.id=d.drafter_id
            JOIN departments dep ON dep.id=u.department_id
            WHERE d.status='APPROVED' AND l.start_date<=:to AND l.end_date>=:from
              AND u.department_id=(SELECT a.department_id FROM users a WHERE a.id=:me)
            """;
        var args = map("me", asker, "from", from, "to", to, "limit", limit);
        long total = db.count("SELECT COUNT(*) " + where, args);
        var rows = db.rows("SELECT u.user_name AS name,dep.name AS department,l.leave_type,l.start_date,l.end_date " + where
                + " ORDER BY l.start_date,u.user_name,l.id LIMIT :limit", args);
        String department = db.rows("SELECT d.name FROM users a JOIN departments d ON d.id=a.department_id WHERE a.id=:me", args)
                .stream().map(row -> (String) row.get("name")).findFirst().orElse(null);
        return new LeaveRows(rows, total, department);
    }

    /** 질문 턴에 붙일 질문자 정보: 이름, 부서, 직급, 역할 이름들. */
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Map<String, Object> findAskerProfile(long asker) {
        var rows = db.rows("""
            SELECT u.user_name AS name,dep.name AS department,p.name AS position
            FROM users u JOIN departments dep ON dep.id=u.department_id LEFT JOIN positions p ON p.id=u.position_id
            WHERE u.id=:me
            """, map("me", asker));
        var profile = new java.util.LinkedHashMap<String, Object>(rows.isEmpty() ? Map.of() : rows.get(0));
        profile.put("roles", db.rows("SELECT r.name FROM user_roles ur JOIN roles r ON r.id=ur.role_id WHERE ur.user_id=:me ORDER BY r.id",
                map("me", asker)).stream().map(row -> (String) row.get("name")).toList());
        return profile;
    }
}
