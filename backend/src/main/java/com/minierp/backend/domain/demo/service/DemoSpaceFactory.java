package com.minierp.backend.domain.demo.service;

import com.minierp.backend.global.exception.ErrorCode;
import com.minierp.backend.global.persistence.SqlStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import static com.minierp.backend.global.persistence.SqlStore.map;
import static com.minierp.backend.global.persistence.SqlStore.number;

/**
 * 방문자 한 명을 위한 시연 공간의 행을 만든다. 호출하는 쪽의 트랜잭션 안에서 실행된다.
 *
 * 결재선이 운영으로 새지 않게 하는 방법:
 * 시연 최상위 부서 → 시연 부서(사원·팀장 소속)로 두고 두 부서의 부서장을 모두 시연 팀장으로 정한다.
 * 휴가 양식의 "부서장 → 상위 부서장"은 둘 다 시연 팀장이라 두 번째 단계가 중복으로 건너뛰어지고,
 * 규칙이 회사 최상위(운영 대표)까지 올라가지 않는다.
 */
@Component
@RequiredArgsConstructor
public class DemoSpaceFactory {
    public record Space(long employeeId, long leaderId, long departmentId) {
    }

    public static final String EMPLOYEE_NAME = "강태오";
    public static final String LEADER_NAME = "박준서";
    private static final int ANNUAL_DAYS = 15;
    private final SqlStore db;
    public Space create(long sessionId, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        Long company = rootDepartment();
        long top = department(sessionId, "시연 공간", "DEMO-" + sessionId + "-T", company);
        long team = department(sessionId, "시연 개발팀", "DEMO-" + sessionId + "-D", top);
        long leader = user(sessionId, "lead", LEADER_NAME, team, position(true), "LEADER", today, now);
        long employee = user(sessionId, "emp", EMPLOYEE_NAME, team, position(false), "EMPLOYEE", today, now);
        db.update("UPDATE departments SET head_user_id=:leader WHERE id IN (:ids)",
                map("leader", leader, "ids", java.util.List.of(top, team)));
        grantLeave(sessionId, employee, now);
        project(sessionId, leader, employee, today, now);
        return new Space(employee, leader, team);
    }

    private Long rootDepartment() {
        var rows = db.rows("SELECT id FROM departments WHERE parent_id IS NULL ORDER BY id LIMIT 1", Map.of());
        return rows.isEmpty() ? null : number(rows.get(0), "id");
    }

    private long department(long sessionId, String name, String code, Long parent) {
        return db.insert(
                "INSERT INTO departments(name,code,parent_id,sort_order,active,demo_session_id) VALUES(:name,:code,:parent,0,1,:session)",
                map("name", name, "code", code, "parent", parent, "session", sessionId));
    }

    private long position(boolean leader) {
        var rows = db.rows("SELECT id FROM positions WHERE name=:name", map("name", leader ? "팀장" : "사원"));
        if (!rows.isEmpty()) {
            return number(rows.get(0), "id");
        }
        // 운영에서 직급 이름을 바꿨다면 가장 낮은/높은 직급으로 대신한다.
        return number(db.one("SELECT id FROM positions ORDER BY rank_order " + (leader ? "DESC" : "ASC") + ",id LIMIT 1",
                Map.of(), ErrorCode.POSITION_NOT_FOUND), "id");
    }

    private long user(
            long sessionId,
            String kind,
            String name,
            long department,
            long position,
            String roleCode,
            LocalDate today,
            LocalDateTime now) {
        // 비밀번호가 없는 계정이라 비밀번호 로그인은 불가능하다. 이메일은 받을 수 없는 주소(.invalid)다.
        long id = db.insert("""
            INSERT INTO users(created_at,user_name,user_email,user_pw,login_id,department_id,position_id,hire_date,
              status,must_change_pw,token_version,demo_session_id)
            VALUES(:now,:name,:email,NULL,:login,:dept,:pos,:hire,'ACTIVE',0,0,:session)
            """, map("now", now, "name", name, "email", "demo-" + sessionId + "-" + kind + "@demo.invalid",
                "login", "demo-" + sessionId + "-" + kind, "dept", department, "pos", position,
                "hire", today.minusYears(2), "session", sessionId));
        var role = db.one("SELECT id FROM roles WHERE code=:code", map("code", roleCode), ErrorCode.ROLE_NOT_FOUND);
        db.update("INSERT INTO user_roles(user_id,role_id) VALUES(:user,:role)",
                map("user", id, "role", number(role, "id")));
        return id;
    }

    private void grantLeave(long sessionId, long employee, LocalDateTime now) {
        grant(sessionId, employee, now.getYear(), now);
        if (now.getMonthValue() == 12) {
            // 연말에 시연하면 다음 해 날짜로 휴가를 신청할 수 있다.
            grant(sessionId, employee, now.getYear() + 1, now);
        }
    }

    private void grant(long sessionId, long employee, int year, LocalDateTime now) {
        db.update("""
            INSERT INTO leave_ledger(user_id,leave_year,entry_type,days,grant_key,memo,created_at)
            VALUES(:user,:year,'GRANT',:days,:key,'시연 연차',:now)
            """, map("user", employee, "year", year, "days", ANNUAL_DAYS,
                "key", "DEMO-" + sessionId + "-" + employee + "-" + year, "now", now));
    }

    private void project(long sessionId, long leader, long employee, LocalDate today, LocalDateTime now) {
        long project = db.insert("""
            INSERT INTO projects(project_key,title,content,start_date,end_date,priority,status,leader_id,
              last_task_seq,created_at,demo_session_id)
            VALUES(:key,'시연 프로젝트','시연을 위해 만든 예시 프로젝트예요.',:start,:end,'MEDIUM','PROGRESS',:leader,5,:now,:session)
            """, map("key", "DM" + sessionId, "start", today, "end", today.plusDays(14), "leader", leader, "now", now,
                "session", sessionId));
        for (long member : new long[] { leader, employee }) {
            db.update("INSERT INTO project_members(project_id,user_id,created_at) VALUES(:p,:u,:now)",
                    map("p", project, "u", member, "now", now));
        }
        card(project, leader, 1, 1024, "로그인 화면 정리", "TODO", "MEDIUM", today.plusDays(3), employee, now);
        card(project, leader, 2, 2048, "결재선 규칙 확인", "TODO", "HIGH", today.plusDays(5), employee, now);
        card(project, leader, 3, 1024, "근태 판정 확인", "DOING", "MEDIUM", today.plusDays(4), employee, now);
        card(project, leader, 4, 2048, "연차 원장 점검", "DOING", "LOW", today.plusDays(7), leader, now);
        card(project, leader, 5, 1024, "배포 점검표 작성", "DONE", "LOW", today.minusDays(1), leader, now);
    }

    private void card(
            long project,
            long actor,
            int no,
            long position,
            String title,
            String status,
            String priority,
            LocalDate end,
            long assignee,
            LocalDateTime now) {
        long task = db.insert("""
            INSERT INTO tasks(project_id,task_no,position,version,created_by,task_title,task_content,end_date,priority,
              task_status,created_at)
            VALUES(:p,:no,:pos,0,:actor,:title,:content,:end,:priority,:status,:now)
            """, map("p", project, "no", no, "pos", position, "actor", actor, "title", title,
                "content", title + " (시연용 카드)", "end", end, "priority", priority, "status", status, "now", now));
        db.update("INSERT INTO task_assignments(task_id,user_id,created_at) VALUES(:t,:u,:now)",
                map("t", task, "u", assignee, "now", now));
    }
}
