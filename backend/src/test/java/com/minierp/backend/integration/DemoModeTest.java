package com.minierp.backend.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.minierp.backend.domain.demo.service.DemoCleanupService;
import com.minierp.backend.global.service.MailService;
import com.minierp.backend.support.DemoTestSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import java.util.*;
import java.util.stream.Collectors;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DemoModeTest extends DemoTestSupport {
    @MockitoBean
    JavaMailSender mailSender;
    @Autowired
    MailService mailService;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping handlerMapping;
    // 시연 사용자가 할 수 있는 쓰기. 이 밖의 쓰기 API는 모두 아래 BLOCKED 표에 있어야 한다.
    private static final Set<String> ALLOWED = Set.of(
            "POST /api/v1/attendance/clock-in", "POST /api/v1/attendance/clock-out",
            "POST /api/v1/approval-documents", "PUT /api/v1/approval-documents/{}",
            "POST /api/v1/approval-documents/{}/submit", "POST /api/v1/approval-documents/{}/approve",
            "POST /api/v1/approval-documents/{}/reject", "POST /api/v1/approval-documents/{}/withdraw",
            "POST /api/v1/approval-documents/line-preview", "POST /api/v1/approval-forms/{}/line-preview",
            "POST /api/v1/leave/days-preview", "POST /api/v1/tasks/{}/move",
            "PATCH /api/v1/notifications/{}/read", "POST /api/v1/notifications/read-all");
    private record Blocked(String method, String url, Object body, String reasonCode) {
        String key() {
            return method + " " + url.replaceAll("/[0-9]+(?=/|$)", "/{}").replaceAll("/(LEAVE|GENERAL)(?=/|$)", "/{}");
        }
    }

    private static final Map<String, Object> EMPTY = Map.of();
    // 막는 쓰기 API 전부. 형식: 메서드, 주소, 본문, 안내에 쓰는 이유 코드
    private static final List<Blocked> BLOCKED = List.of(
            new Blocked("POST", "/api/v1/users", EMPTY, "MAIL"),
            new Blocked("POST", "/api/v1/users/999999/invitation", null, "MAIL"),
            new Blocked("PATCH", "/api/v1/users/999999", EMPTY, "SECURITY"),
            new Blocked("PATCH", "/api/v1/users/999999/status", EMPTY, "SECURITY"),
            new Blocked("PUT", "/api/v1/users/999999/roles", EMPTY, "SECURITY"),
            new Blocked("PATCH", "/api/v1/me/password", EMPTY, "SECURITY"),
            new Blocked("POST", "/api/v1/roles", EMPTY, "SECURITY"),
            new Blocked("PATCH", "/api/v1/roles/999999", EMPTY, "SECURITY"),
            new Blocked("DELETE", "/api/v1/roles/999999", null, "SECURITY"),
            new Blocked("PUT", "/api/v1/roles/999999/permissions", EMPTY, "SECURITY"),
            new Blocked("POST", "/api/v1/roles/999999/members", EMPTY, "SECURITY"),
            new Blocked("DELETE", "/api/v1/roles/999999/members/999999", null, "SECURITY"),
            new Blocked("POST", "/api/v1/departments", EMPTY, "SECURITY"),
            new Blocked("PATCH", "/api/v1/departments/999999", EMPTY, "SECURITY"),
            new Blocked("PATCH", "/api/v1/departments/999999/parent", EMPTY, "SECURITY"),
            new Blocked("DELETE", "/api/v1/departments/999999", null, "SECURITY"),
            new Blocked("PUT", "/api/v1/departments/999999/head", EMPTY, "SECURITY"),
            new Blocked("DELETE", "/api/v1/departments/999999/head", null, "SECURITY"),
            new Blocked("PUT", "/api/v1/departments/999999/work-schedule", EMPTY, "SECURITY"),
            new Blocked("PUT", "/api/v1/work-schedules/default", EMPTY, "SECURITY"),
            new Blocked("POST", "/api/v1/positions", EMPTY, "SECURITY"),
            new Blocked("PATCH", "/api/v1/positions/999999", EMPTY, "SECURITY"),
            new Blocked("DELETE", "/api/v1/positions/999999", null, "SECURITY"),
            new Blocked("PUT", "/api/v1/positions/order", EMPTY, "SECURITY"),
            new Blocked("POST", "/api/v1/holidays", EMPTY, "SECURITY"),
            new Blocked("PATCH", "/api/v1/holidays/999999", EMPTY, "SECURITY"),
            new Blocked("DELETE", "/api/v1/holidays/999999", null, "SECURITY"),
            new Blocked("PATCH", "/api/v1/approval-forms/LEAVE", EMPTY, "SECURITY"),
            new Blocked("PUT", "/api/v1/approval-forms/LEAVE/steps", EMPTY, "SECURITY"),
            new Blocked("POST", "/api/v1/leave/admin/adjustments", EMPTY, "SECURITY"),
            new Blocked("POST", "/api/v1/leave/admin/grant-runs", EMPTY, "SECURITY"),
            new Blocked("POST", "/api/v1/attendance/rejudge", EMPTY, "COST"),
            new Blocked("POST", "/api/v1/projects", EMPTY, "SCOPE"),
            new Blocked("PATCH", "/api/v1/projects/999999", EMPTY, "SCOPE"),
            new Blocked("PUT", "/api/v1/projects/999999/members", EMPTY, "SCOPE"),
            new Blocked("POST", "/api/v1/projects/999999/tasks", EMPTY, "SCOPE"),
            new Blocked("PATCH", "/api/v1/tasks/999999", EMPTY, "SCOPE"),
            new Blocked("DELETE", "/api/v1/approval-documents/999999", null, "SCOPE"),
            new Blocked("POST", "/api/v1/approval-documents/999999/resubmit", null, "SCOPE"),
            // 조회지만 서버 CPU를 많이 쓰는 근태표 내려받기
            new Blocked("GET", "/api/v1/attendance/monthly/export?month=2026-04", null, "COST"));

    @Test
    void everyWriteApiIsEitherAllowedOrInTheBlockedTable() {
        Set<String> blocked = BLOCKED.stream().map(Blocked::key).collect(Collectors.toSet());
        Set<String> unclassified = new TreeSet<>();
        int writes = 0;
        for (var info : handlerMapping.getHandlerMethods().keySet()) {
            for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                if (pattern.startsWith("/api/v1/auth/") || pattern.startsWith("/api/v1/demo/")
                        || !pattern.startsWith("/api/v1/")) {
                    continue;
                }
                for (RequestMethod method : info.getMethodsCondition().getMethods()) {
                    if (method == RequestMethod.GET || method == RequestMethod.OPTIONS
                            || method == RequestMethod.HEAD) {
                        continue;
                    }
                    writes++;
                    String key = method + " " + pattern.replaceAll("\\{[^}]*\\}", "{}");
                    if (!ALLOWED.contains(key) && !blocked.contains(key)) {
                        unclassified.add(key);
                    }
                }
            }
        }
        System.out.printf("DEMO_WRITE_APIS total=%d allowed=%d blocked_rows=%d%n", writes, ALLOWED.size(),
                BLOCKED.size());
        assertThat(unclassified).as("허용 목록에도 막는 표에도 없는 쓰기 API").isEmpty();
    }

    @Test
    void blockedWritesAre403ForDemoUsersAndUnchangedForOperatingUsers() throws Exception {
        var started = startOk("10.1.0.1");
        String employeeDemo = started.path("accessToken").asText();
        String leaderDemo = data(send(HttpMethod.POST, "/api/v1/demo/switch", employeeDemo, Map.of("role", "LEADER")))
                .path("accessToken").asText();
        for (Blocked row : BLOCKED) {
            for (String token : List.of(employeeDemo, leaderDemo)) {
                var response = send(HttpMethod.valueOf(row.method()), row.url(), token, row.body());
                response.andExpect(status().isForbidden());
                var json = body(response);
                assertThat(json.path("error").path("code").asText()).as(row.key()).isEqualTo("DEMO_BLOCKED");
                assertThat(json.path("error").path("message").asText()).isEqualTo("시연에서는 막아 둔 기능이에요.");
                assertThat(json.path("error").path("details").path("reasonCode").asText()).as(row.key())
                        .isEqualTo(row.reasonCode());
                assertThat(json.path("error").path("details").path("reason").asText()).isNotBlank();
            }
            // 운영 사용자는 이 막기의 영향을 받지 않는다. (없는 번호나 빈 본문이라 업무 오류가 날 수는 있다.)
            var ops = send(HttpMethod.valueOf(row.method()), row.url(), chiefToken, row.body());
            // 내려받기는 JSON이 아니므로 본문 글자로 확인한다.
            String opsText = ops.andReturn().getResponse().getContentAsString();
            assertThat(opsText).as("운영 " + row.key()).doesNotContain("DEMO_BLOCKED");
            assertThat(ops.andReturn().getResponse().getStatus()).as("운영 " + row.key()).isNotEqualTo(401);
        }
        System.out.printf("DEMO_BLOCKED_TABLE rows=%d demo_users=2 ops_user=1%n", BLOCKED.size());
        // 막힌 요청은 쓰기 횟수에 세지 않는다.
        assertThat(data(send(HttpMethod.GET, "/api/v1/demo/status", employeeDemo, null)).path("writesUsed").asInt())
                .isZero();
    }

    @Test
    void availabilityAnswers200WhenEnabledSoTheLoginScreenShowsTheButton() throws Exception {
        assertThat(data(send(HttpMethod.GET, "/api/v1/demo/available", null, null)).path("enabled").asBoolean()).isTrue();
    }

    @Test
    void startCreatesASpaceWhereOnlyAPasswordlessEmployeeExists() throws Exception {
        var started = startOk("10.2.0.1");
        assertThat(started.path("tokenType").asText()).isEqualTo("Bearer");
        assertThat(started.path("user").path("name").asText()).isEqualTo("강태오");
        assertThat(started.path("demo").path("role").asText()).isEqualTo("EMPLOYEE");
        assertThat(started.path("demo").path("remainingSeconds").asLong()).isBetween(7190L, 7200L);
        assertThat(started.path("demo").path("writesRemaining").asInt()).isEqualTo(50);
        long session = sessionIdOf(started);
        assertThat(count("users WHERE demo_session_id=" + session)).isEqualTo(2);
        assertThat(count("departments WHERE demo_session_id=" + session)).isEqualTo(2);
        assertThat(count("projects WHERE demo_session_id=" + session)).isEqualTo(1);
        assertThat(count("tasks t JOIN projects p ON p.id=t.project_id WHERE p.demo_session_id=" + session)).isEqualTo(5);
        assertThat(count("users WHERE demo_session_id=" + session + " AND user_pw IS NULL AND user_email LIKE '%@demo.invalid'"))
                .isEqualTo(2);
        long employeeId = started.path("user").path("id").asLong();
        assertThat(jdbc.queryForObject(
                "SELECT SUM(days) FROM leave_ledger WHERE user_id=? AND entry_type='GRANT' AND leave_year=?",
                java.math.BigDecimal.class, employeeId, clock.instant().atZone(clock.getZone()).getYear()))
                .isEqualByComparingTo("15");
        // 실제 IP는 저장하지 않고 해시만 저장한다.
        String hash = jdbc.queryForObject("SELECT client_ip_hash FROM demo_sessions WHERE id=?", String.class, session);
        assertThat(hash).hasSize(64).doesNotContain("10.2.0.1");
        // 비밀번호 로그인은 불가능하다.
        String loginId = jdbc.queryForObject("SELECT login_id FROM users WHERE id=?", String.class, employeeId);
        send(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("id", loginId, "password", "Password1!"))
                .andExpect(status().isUnauthorized());
        assertThat(data(send(HttpMethod.GET, "/api/v1/leave/balance", started.path("accessToken").asText(), null))
                .path("available").decimalValue()).isEqualByComparingTo("15");
    }

    @Test
    void switchStaysInsideTheSameSpaceAndEndExpiresTokensAtOnce() throws Exception {
        var a = startOk("10.3.0.1");
        var b = startOk("10.3.0.2");
        long sessionA = sessionIdOf(a);
        long sessionB = sessionIdOf(b);
        var leaderA = data(send(HttpMethod.POST, "/api/v1/demo/switch", a.path("accessToken").asText(),
                Map.of("role", "LEADER")));
        assertThat(leaderA.path("user").path("name").asText()).isEqualTo("박준서");
        assertThat(leaderA.path("demo").path("role").asText()).isEqualTo("LEADER");
        assertThat(jdbc.queryForObject("SELECT demo_session_id FROM users WHERE id=?", Long.class,
                leaderA.path("user").path("id").asLong())).isEqualTo(sessionA).isNotEqualTo(sessionB);
        // 팀장 토큰으로 다시 사원으로 돌아와도 같은 공간이다.
        var back = data(send(HttpMethod.POST, "/api/v1/demo/switch", leaderA.path("accessToken").asText(),
                Map.of("role", "EMPLOYEE")));
        assertThat(back.path("user").path("id").asLong()).isEqualTo(a.path("user").path("id").asLong());
        send(HttpMethod.POST, "/api/v1/demo/switch", a.path("accessToken").asText(), Map.of("role", "ADMIN"))
                .andExpect(status().isBadRequest());
        // 운영 사용자는 시연 제어를 쓸 수 없다.
        send(HttpMethod.POST, "/api/v1/demo/switch", chiefToken, Map.of("role", "LEADER"))
                .andExpect(status().isForbidden());
        send(HttpMethod.GET, "/api/v1/demo/status", chiefToken, null).andExpect(status().isForbidden());
        send(HttpMethod.GET, "/api/v1/demo/status", null, null).andExpect(status().isUnauthorized());
        // 끝내기: 바로 만료되어 이후 토큰이 401이다. 다른 공간은 그대로다.
        send(HttpMethod.POST, "/api/v1/demo/end", a.path("accessToken").asText(), null).andExpect(status().isOk());
        send(HttpMethod.GET, "/api/v1/me", a.path("accessToken").asText(), null).andExpect(status().isUnauthorized());
        send(HttpMethod.GET, "/api/v1/me", leaderA.path("accessToken").asText(), null)
                .andExpect(status().isUnauthorized());
        send(HttpMethod.GET, "/api/v1/me", b.path("accessToken").asText(), null).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT ended_at IS NOT NULL FROM demo_sessions WHERE id=?", Boolean.class,
                sessionA)).isTrue();
    }

    @Test
    void demoUsersSeeNothingOutsideTheirOwnSpace() throws Exception {
        var a = startOk("10.4.0.1");
        var b = startOk("10.4.0.2");
        long sessionA = sessionIdOf(a);
        long sessionB = sessionIdOf(b);
        String employeeA = a.path("accessToken").asText();
        String leaderA = data(send(HttpMethod.POST, "/api/v1/demo/switch", employeeA, Map.of("role", "LEADER")))
                .path("accessToken").asText();
        // 운영 쪽에도 데이터를 만들어 둔다: 휴가 문서, 프로젝트, 알림.
        long opsProject = project(leader, 3);
        long opsDocument = draft("GENERAL", Map.of("content", "운영 품의"));
        submit(opsDocument);
        jdbc.update("INSERT INTO notifications(user_id,type,title,link,created_at) VALUES(?,'TASK_ASSIGNED','운영 알림','/x',?)",
                employee.getId(), java.time.LocalDateTime.now(clock));
        Set<Long> spaceUsers = new HashSet<>(jdbc.queryForList("SELECT id FROM users WHERE demo_session_id=?",
                Long.class, sessionA));
        List<String> urls = List.of("/api/v1/users/lookup?size=100", "/api/v1/users?size=100", "/api/v1/users/lookup?q=%EC%9A%B4%EC%98%81&size=100",
                "/api/v1/departments/tree", "/api/v1/home", "/api/v1/approval-inbox?box=todo",
                "/api/v1/approval-inbox/counts", "/api/v1/notifications", "/api/v1/projects", "/api/v1/calendar/events?year=2026&month=4",
                "/api/v1/leave/admin/balances?year=2026", "/api/v1/attendance/monthly?month=2026-04", "/api/v1/menus",
                "/api/v1/approval-forms", "/api/v1/attendance/today", "/api/v1/leave/balance", "/api/v1/me");
        int seen = 0;
        for (String url : urls) {
            for (String token : List.of(employeeA, leaderA)) {
                var response = send(HttpMethod.GET, url, token, null);
                int code = response.andReturn().getResponse().getStatus();
                String text = response.andReturn().getResponse().getContentAsString();
                assertThat(code).as(url).isLessThan(500);
                for (String opsName : OPS_NAMES) {
                    assertThat(text).as(url + " 응답에 운영 사원 이름").doesNotContain(opsName);
                }
                assertThat(text).as(url).doesNotContain("운영 품의").doesNotContain("운영 알림");
                assertThat(text).as(url + " 다른 시연 공간").doesNotContain("DEMO-" + sessionB);
                if (code == 200) {
                    seen++;
                }
            }
        }
        System.out.printf("DEMO_SCOPE_URLS urls=%d responses_ok=%d ops_names_found=0%n", urls.size(), seen);
        // 사원 찾기·사원 목록은 시연 공간의 두 사람뿐이다.
        for (String token : List.of(employeeA, leaderA)) {
            var lookup = data(send(HttpMethod.GET, "/api/v1/users/lookup?size=100", token, null));
            assertThat(ids(lookup)).containsExactlyInAnyOrderElementsOf(spaceUsers);
        }
        var list = data(send(HttpMethod.GET, "/api/v1/users?size=100", leaderA, null));
        assertThat(ids(list.path("content"))).isNotEmpty().isSubsetOf(spaceUsers);
        // 조직도: 시연 최상위 부서부터 보이고 운영 부서·부서장은 없다.
        var tree = data(send(HttpMethod.GET, "/api/v1/departments/tree", leaderA, null));
        assertThat(tree.path("name").asText()).isEqualTo("시연 공간");
        assertThat(departmentIds(tree)).containsExactlyInAnyOrderElementsOf(
                jdbc.queryForList("SELECT id FROM departments WHERE demo_session_id=?", Long.class, sessionA));
        send(HttpMethod.GET, "/api/v1/departments/2", leaderA, null).andExpect(status().isNotFound());
        send(HttpMethod.GET, "/api/v1/departments/1", leaderA, null).andExpect(status().isNotFound());
        // 운영 사원·다른 시연 공간 사용자의 상세는 볼 수 없다.
        send(HttpMethod.GET, "/api/v1/users/" + employee.getId(), leaderA, null).andExpect(status().isForbidden());
        send(HttpMethod.GET, "/api/v1/users/" + chief.getId(), employeeA, null).andExpect(status().isForbidden());
        long otherUser = jdbc.queryForObject("SELECT id FROM users WHERE demo_session_id=? LIMIT 1", Long.class, sessionB);
        send(HttpMethod.GET, "/api/v1/users/" + otherUser, leaderA, null).andExpect(status().isForbidden());
        // 프로젝트: 자기 공간의 프로젝트 하나뿐이고, 운영 프로젝트는 번호를 알아도 열리지 않는다.
        var projects = data(send(HttpMethod.GET, "/api/v1/projects", leaderA, null));
        assertThat(projects.path("content")).hasSize(1);
        send(HttpMethod.GET, "/api/v1/projects/" + opsProject, leaderA, null).andExpect(status().is4xxClientError());
        send(HttpMethod.GET, "/api/v1/projects/" + opsProject + "/board", employeeA, null).andExpect(status().is4xxClientError());
        // 결재함에는 운영 문서가 없고, 운영 결재함에도 시연 문서가 없다.
        send(HttpMethod.GET, "/api/v1/approval-documents/" + opsDocument, employeeA, null).andExpect(status().is4xxClientError());
        // 반대로 운영 쪽: 사원 찾기·사원 목록·조직도에 시연 공간이 보이지 않는다.
        assertThat(ids(data(send(HttpMethod.GET, "/api/v1/users/lookup?size=100", chiefToken, null))))
                .doesNotContainAnyElementsOf(allDemoUsers());
        assertThat(ids(data(send(HttpMethod.GET, "/api/v1/users?size=100", chiefToken, null)).path("content")))
                .doesNotContainAnyElementsOf(allDemoUsers());
        assertThat(departmentIds(data(send(HttpMethod.GET, "/api/v1/departments/tree", chiefToken, null))))
                .doesNotContainAnyElementsOf(jdbc.queryForList("SELECT id FROM departments WHERE demo_session_id IS NOT NULL", Long.class));
        assertThat(data(send(HttpMethod.GET, "/api/v1/projects", chiefToken, null)).toString()).doesNotContain("시연 프로젝트");
        // 알림은 본인 것뿐: 시연 사용자 알림 수는 0, 운영 알림은 그대로
        assertThat(count("notifications WHERE user_id IN (" + String.join(",", allDemoUsers().stream().map(String::valueOf).toList()) + ")"))
                .isZero();
    }

    /** 시연 사용자 한 명이 출근하고 휴가를 상신해, 팀장이 승인하기까지 진행해 근태·연차·결재·알림·캘린더 행을 만든다. */
    private void demoActivity(JsonNode started) throws Exception {
        String employeeDemo = started.path("accessToken").asText();
        String leaderDemo = data(send(HttpMethod.POST, "/api/v1/demo/switch", employeeDemo, Map.of("role", "LEADER")))
                .path("accessToken").asText();
        send(HttpMethod.POST, "/api/v1/attendance/clock-in", employeeDemo, null).andExpect(status().isOk());
        long doc = data(send(HttpMethod.POST, "/api/v1/approval-documents", employeeDemo, Map.of("formCode", "LEAVE",
                "title", "시연 휴가", "body", leaveBody("ANNUAL", date.plusDays(7), date.plusDays(7))))).path("id").asLong();
        send(HttpMethod.POST, "/api/v1/approval-documents/" + doc + "/submit", employeeDemo, null)
                .andExpect(status().is2xxSuccessful());
        send(HttpMethod.POST, "/api/v1/approval-documents/" + doc + "/approve", leaderDemo, Map.of("comment", "승인"))
                .andExpect(status().is2xxSuccessful());
        // 승인 대기 중인 문서와 알림도 하나 남겨 둔다.
        long pending = data(send(HttpMethod.POST, "/api/v1/approval-documents", employeeDemo, Map.of("formCode", "GENERAL",
                "title", "시연 품의", "body", Map.of("content", "내용")))).path("id").asLong();
        send(HttpMethod.POST, "/api/v1/approval-documents/" + pending + "/submit", employeeDemo, null)
                .andExpect(status().is2xxSuccessful());
    }

    @Test
    void operatingViewsNeverShowDemoSpacesAndDirectOpensAreRefused() throws Exception {
        var a = startOk("10.13.0.1");
        var b = startOk("10.13.0.2");
        demoActivity(a);
        demoActivity(b);
        // 운영 쪽에도 같은 종류의 행을 만든다: 승인된 휴가, 프로젝트, 출근.
        long opsLeave = submittedLeave();
        data(send(HttpMethod.POST, "/api/v1/approval-documents/" + opsLeave + "/approve", leaderToken, Map.of("comment", "승인")));
        project(leader, 3);
        send(HttpMethod.POST, "/api/v1/attendance/clock-in", employeeToken, null).andExpect(status().isOk());
        List<Long> sessions = jdbc.queryForList("SELECT id FROM demo_sessions", Long.class);
        List<String> forbidden = new ArrayList<>(List.of("강태오", "박준서", "시연 공간", "시연 개발팀", "시연 프로젝트",
                "demo-", "DEMO-", "@demo.invalid", "시연 휴가", "시연 품의"));
        for (long id : sessions) {
            forbidden.add("\"DM" + id + "\"");
            forbidden.add("DM" + id + "-");
        }
        forbidden.addAll(jdbc.queryForList("SELECT d.doc_no FROM approval_documents d JOIN users u ON u.id=d.drafter_id WHERE u.demo_session_id IS NOT NULL AND d.doc_no IS NOT NULL", String.class));
        List<String> urls = List.of("/api/v1/users/lookup?size=100", "/api/v1/users?size=100",
                "/api/v1/users/lookup?q=%EA%B0%95&size=100", "/api/v1/departments/tree", "/api/v1/home",
                "/api/v1/approval-inbox?box=todo", "/api/v1/approval-inbox/counts", "/api/v1/notifications",
                "/api/v1/projects", "/api/v1/calendar/events?year=2026&month=4",
                "/api/v1/leave/admin/balances?year=2026", "/api/v1/attendance/monthly?month=2026-04", "/api/v1/menus",
                "/api/v1/approval-forms", "/api/v1/attendance/today", "/api/v1/leave/balance", "/api/v1/me",
                // 시연 부서를 직접 가리키는 조회와 다른 결재함
                "/api/v1/approval-inbox?box=mine", "/api/v1/approval-inbox?box=done", "/api/v1/approval-inbox?box=in-progress",
                "/api/v1/approval-inbox?box=reference", "/api/v1/approval-inbox?box=drafts",
                "/api/v1/leave/admin/grant-runs", "/api/v1/leave/policy", "/api/v1/attendance/me?month=2026-04");
        int checked = 0;
        for (String token : List.of(chiefToken, leaderToken)) {
            for (String url : urls) {
                var response = send(HttpMethod.GET, url, token, null);
                int code = response.andReturn().getResponse().getStatus();
                String text = response.andReturn().getResponse().getContentAsString();
                assertThat(code).as(url).isLessThan(500);
                for (String word : forbidden) {
                    assertThat(text).as(url + " 응답에 시연 흔적 [" + word + "]").doesNotContain(word);
                }
                checked++;
            }
        }
        System.out.printf("DEMO_OPS_VIEW urls=%d callers=2 responses=%d demo_traces=0%n", urls.size(), checked);
        // 시연 부서·사용자를 조건으로 직접 가리켜도 비어 있어야 한다.
        long demoTeam = jdbc.queryForObject("SELECT id FROM departments WHERE code=?", Long.class, "DEMO-" + sessions.get(0) + "-D");
        long demoTop = jdbc.queryForObject("SELECT id FROM departments WHERE code=?", Long.class, "DEMO-" + sessions.get(0) + "-T");
        for (String token : List.of(chiefToken, leaderToken)) {
            for (String url : List.of("/api/v1/users?departmentId=" + demoTeam + "&includeSubDepartments=true&size=100",
                    "/api/v1/users/lookup?departmentId=" + demoTeam + "&size=100",
                    "/api/v1/attendance/monthly?month=2026-04&departmentId=" + demoTeam,
                    "/api/v1/leave/admin/balances?year=2026&departmentId=" + demoTeam)) {
                var response = send(HttpMethod.GET, url, token, null);
                int code = response.andReturn().getResponse().getStatus();
                String text = response.andReturn().getResponse().getContentAsString();
                for (String word : forbidden) {
                    assertThat(text).as(url + " [" + word + "]").doesNotContain(word);
                }
                System.out.printf("DEMO_OPS_FILTER url=%s caller=%s status=%d%n", url.replaceAll("\\d+", "N"), token.equals(chiefToken) ? "chief" : "leader", code);
            }
        }
        // 번호를 알고 직접 열어도 보이면 안 된다(404 또는 403).
        long demoUser = jdbc.queryForObject("SELECT id FROM users WHERE demo_session_id=? LIMIT 1", Long.class, sessions.get(0));
        long demoDoc = jdbc.queryForObject("SELECT d.id FROM approval_documents d JOIN users u ON u.id=d.drafter_id WHERE u.demo_session_id=? LIMIT 1", Long.class, sessions.get(0));
        long demoProject = jdbc.queryForObject("SELECT id FROM projects WHERE demo_session_id=?", Long.class, sessions.get(0));
        long demoTask = jdbc.queryForObject("SELECT id FROM tasks WHERE project_id=? LIMIT 1", Long.class, demoProject);
        long demoNotification = jdbc.queryForObject("SELECT n.id FROM notifications n JOIN users u ON u.id=n.user_id WHERE u.demo_session_id=? LIMIT 1", Long.class, sessions.get(0));
        Map<String, String> direct = new LinkedHashMap<>();
        direct.put("사용자", "/api/v1/users/" + demoUser);
        direct.put("시연 부서", "/api/v1/departments/" + demoTeam);
        direct.put("시연 최상위 부서", "/api/v1/departments/" + demoTop);
        direct.put("결재 문서", "/api/v1/approval-documents/" + demoDoc);
        direct.put("프로젝트", "/api/v1/projects/" + demoProject);
        direct.put("프로젝트 보드", "/api/v1/projects/" + demoProject + "/board");
        direct.put("업무", "/api/v1/tasks/" + demoTask);
        direct.put("근태 기록", "/api/v1/attendance/records/" + demoUser + "/" + date);
        direct.put("연차 원장", "/api/v1/leave/admin/ledger/" + demoUser);
        for (var entry : direct.entrySet()) {
            for (String token : List.of(chiefToken, leaderToken)) {
                var response = send(HttpMethod.GET, entry.getValue(), token, null);
                int code = response.andReturn().getResponse().getStatus();
                System.out.printf("DEMO_OPS_DIRECT target=%s caller=%s status=%d%n", entry.getKey(), token.equals(chiefToken) ? "chief" : "leader", code);
                assertThat(code).as("운영 " + (token.equals(chiefToken) ? "대표" : "팀장") + "가 시연 " + entry.getKey() + "를 직접 열기").isIn(403, 404);
            }
        }
        // 알림 읽음 처리도 남의 것은 안 된다.
        assertThat(send(HttpMethod.PATCH, "/api/v1/notifications/" + demoNotification + "/read", chiefToken, null).andReturn().getResponse().getStatus()).isIn(403, 404);
        assertThat(jdbc.queryForObject("SELECT read_at IS NULL FROM notifications WHERE id=?", Boolean.class, demoNotification)).isTrue();
    }

    @Test
    void leaveFlowFinishesInsideTheSpaceAndNeverReachesOperatingPeople() throws Exception {
        var started = startOk("10.5.0.1");
        long session = sessionIdOf(started);
        String employeeDemo = started.path("accessToken").asText();
        String leaderDemo = data(send(HttpMethod.POST, "/api/v1/demo/switch", employeeDemo, Map.of("role", "LEADER")))
                .path("accessToken").asText();
        long leaderId = sessionOf("박준서", session);
        // 카드 2: 결재선 미리보기와 차감 일수 미리보기는 쓰기 횟수에 세지 않는다.
        var preview = data(send(HttpMethod.POST, "/api/v1/approval-documents/line-preview", employeeDemo,
                Map.of("formCode", "LEAVE")));
        assertThat(preview.path("finalLine")).hasSize(1);
        assertThat(preview.path("finalLine").get(0).path("id").asLong()).isEqualTo(leaderId);
        // 상위 부서장 단계는 같은 사람이라 건너뛴다(운영 대표까지 올라가지 않는다).
        assertThat(preview.path("rows").get(1).path("status").asText()).isEqualTo("SKIPPED");
        var days = data(send(HttpMethod.POST, "/api/v1/leave/days-preview", employeeDemo,
                leaveBody("ANNUAL", date.plusDays(7), date.plusDays(7))));
        assertThat(days.toString()).contains("15");
        // 상신
        long id = data(send(HttpMethod.POST, "/api/v1/approval-documents", employeeDemo,
                Map.of("formCode", "LEAVE", "title", "시연 휴가", "body", leaveBody("ANNUAL", date.plusDays(7), date.plusDays(7)))))
                .path("id").asLong();
        send(HttpMethod.POST, "/api/v1/approval-documents/" + id + "/submit", employeeDemo, null).andExpect(status().is2xxSuccessful());
        assertThat(jdbc.queryForList("SELECT approver_id FROM approval_lines WHERE document_id=? AND status IN ('PENDING','WAITING')",
                Long.class, id)).containsExactly(leaderId);
        assertThat(count("approval_lines WHERE document_id=" + id + " AND approver_id NOT IN (SELECT id FROM users WHERE demo_session_id=" + session + ")"))
                .as("운영 사원에게 간 결재선").isZero();
        assertThat(count("notifications WHERE user_id=" + leaderId + " AND document_id=" + id)).isEqualTo(1);
        // 카드 3: 팀장의 대기 배지
        assertThat(data(send(HttpMethod.GET, "/api/v1/approval-inbox/counts", leaderDemo, null)).toString()).contains("1");
        // 카드 4: 팀장 승인 → 연차 확정
        send(HttpMethod.POST, "/api/v1/approval-documents/" + id + "/approve", leaderDemo, Map.of("comment", "승인"))
                .andExpect(status().is2xxSuccessful());
        assertThat(jdbc.queryForObject("SELECT status FROM approval_documents WHERE id=?", String.class, id)).isEqualTo("APPROVED");
        var balance = data(send(HttpMethod.GET, "/api/v1/leave/balance", employeeDemo, null));
        assertThat(balance.path("used").decimalValue()).isEqualByComparingTo("1");
        assertThat(balance.path("reserved").decimalValue()).isEqualByComparingTo("0");
        assertThat(balance.path("available").decimalValue()).isEqualByComparingTo("14");
        // 운영 사원에게는 결재도 알림도 가지 않았다. 인사 담당(참조)도 운영 사원이라 받지 않는다.
        List<Long> ops = List.of(employee.getId(), leader.getId(), chief.getId(), outsider.getId());
        String in = String.join(",", ops.stream().map(String::valueOf).toList());
        assertThat(count("notifications WHERE user_id IN (" + in + ")")).isZero();
        assertThat(count("approval_lines WHERE approver_id IN (" + in + ")")).isZero();
        assertThat(count("approval_histories WHERE actor_id IN (" + in + ")")).isZero();
        // 팀장이 직접 기안한 휴가는 운영 대표에게 올라가지 않고 결재자를 찾을 수 없다고 막힌다.
        leaderDraftsStayInside(leaderDemo, ops);
        // 카드 5: 결재선에 본인을 넣으면 서버가 거절한다.
        send(HttpMethod.POST, "/api/v1/approval-documents", employeeDemo, Map.of("formCode", "GENERAL", "title", "본인 결재", "body",
                Map.of("content", "내용"), "line", List.of(Map.of("userId", started.path("user").path("id").asLong(), "lineKind", "APPROVER"))))
                .andExpect(status().isBadRequest());
        // 운영 사원을 결재선에 넣으려 해도 거절한다.
        var toOps = send(HttpMethod.POST, "/api/v1/approval-documents", employeeDemo, Map.of("formCode", "GENERAL", "title", "운영 결재", "body",
                Map.of("content", "내용"), "line", List.of(Map.of("userId", chief.getId(), "lineKind", "APPROVER"))));
        toOps.andExpect(status().is4xxClientError());
        assertThat(body(toOps).path("error").path("code").asText()).isEqualTo("APPROVER_NOT_FOUND");
    }

    private void leaderDraftsStayInside(String leaderDemo, List<Long> ops) throws Exception {
        long id = data(send(HttpMethod.POST, "/api/v1/approval-documents", leaderDemo,
                Map.of("formCode", "GENERAL", "title", "팀장 품의", "body", Map.of("content", "내용"))))
                .path("id").asLong();
        var submit = send(HttpMethod.POST, "/api/v1/approval-documents/" + id + "/submit", leaderDemo, null);
        submit.andExpect(status().isForbidden());
        var error = body(submit).path("error");
        assertThat(error.path("code").asText()).isEqualTo("DEMO_BLOCKED");
        assertThat(error.path("details").path("reason").asText()).isEqualTo("사원이 기안하고 팀장이 결재하는 흐름만 열어 두었어요");
        assertThat(count("approval_lines WHERE document_id=" + id)).isZero();
    }

    @Test
    void demoLeaderDraftIsRefusedWithGuidanceAndNothingReachesOperatingPeople() throws Exception {
        var started = startOk("10.14.0.1");
        long session = sessionIdOf(started);
        String leaderDemo = data(send(HttpMethod.POST, "/api/v1/demo/switch", started.path("accessToken").asText(),
                Map.of("role", "LEADER"))).path("accessToken").asText();
        List<Long> ops = List.of(employee.getId(), leader.getId(), chief.getId(), outsider.getId());
        String in = String.join(",", ops.stream().map(String::valueOf).toList());
        for (String form : List.of("LEAVE", "GENERAL")) {
            // 결재선 미리보기에서도 같은 안내가 나온다.
            var preview = send(HttpMethod.POST, "/api/v1/approval-documents/line-preview", leaderDemo, Map.of("formCode", form));
            preview.andExpect(status().isForbidden());
            assertThat(body(preview).path("error").path("details").path("reason").asText())
                    .isEqualTo("사원이 기안하고 팀장이 결재하는 흐름만 열어 두었어요");
        }
        long id = data(send(HttpMethod.POST, "/api/v1/approval-documents", leaderDemo, Map.of("formCode", "LEAVE", "title", "팀장 휴가",
                "body", leaveBody("ANNUAL", date.plusDays(7), date.plusDays(7))))).path("id").asLong();
        var submit = send(HttpMethod.POST, "/api/v1/approval-documents/" + id + "/submit", leaderDemo, null);
        submit.andExpect(status().isForbidden());
        assertThat(body(submit).path("error").path("code").asText()).isEqualTo("DEMO_BLOCKED");
        assertThat(jdbc.queryForObject("SELECT status FROM approval_documents WHERE id=?", String.class, id)).isEqualTo("DRAFT");
        assertThat(count("approval_lines WHERE document_id=" + id)).isZero();
        assertThat(count("approval_lines WHERE approver_id IN (" + in + ")")).isZero();
        assertThat(count("notifications WHERE user_id IN (" + in + ")")).isZero();
        assertThat(count("approval_histories WHERE actor_id IN (" + in + ") AND document_id=" + id)).isZero();
        // 운영 쪽 결재함도 비어 있다.
        assertThat(data(send(HttpMethod.GET, "/api/v1/approval-inbox/counts", chiefToken, null)).toString()).doesNotContain("팀장 휴가");
        System.out.println("DEMO_LEADER_DRAFT refused=403 ops_lines=0 ops_notifications=0 session=" + (session > 0));
    }

    @Test
    void attendanceAndBoardMovesWorkAndCountAsWrites() throws Exception {
        var started = startOk("10.6.0.1");
        String employeeDemo = started.path("accessToken").asText();
        // 카드 1: 출근 판정
        var in = data(send(HttpMethod.POST, "/api/v1/attendance/clock-in", employeeDemo, null));
        assertThat(in.path("canClockOut").asBoolean()).isTrue();
        assertThat(in.path("inResult").asText()).isEqualTo("LATE");
        // 카드 7: 카드 옮기기
        long session = sessionIdOf(started);
        long task = jdbc.queryForObject("SELECT t.id FROM tasks t JOIN projects p ON p.id=t.project_id WHERE p.demo_session_id=? AND t.task_status='TODO' ORDER BY t.task_no LIMIT 1", Long.class, session);
        send(HttpMethod.POST, "/api/v1/tasks/" + task + "/move", employeeDemo, Map.of("status", "DOING", "version", 0))
                .andExpect(status().is2xxSuccessful());
        assertThat(jdbc.queryForObject("SELECT task_status FROM tasks WHERE id=?", String.class, task)).isEqualTo("DOING");
        // 같은 카드를 낡은 버전으로 다시 옮기면 409
        send(HttpMethod.POST, "/api/v1/tasks/" + task + "/move", employeeDemo, Map.of("status", "DONE", "version", 0))
                .andExpect(status().isConflict());
        var status = data(send(HttpMethod.GET, "/api/v1/demo/status", employeeDemo, null));
        assertThat(status.path("writesUsed").asInt()).isEqualTo(3);
        assertThat(status.path("writesRemaining").asInt()).isEqualTo(47);
        assertThat(jdbc.queryForObject("SELECT write_count FROM demo_sessions WHERE id=?", Integer.class, session)).isEqualTo(3);
    }

    @Test
    void mailIsNeverSentForDemoUsers() throws Exception {
        var started = startOk("10.7.0.1");
        String token = started.path("accessToken").asText();
        long employeeId = started.path("user").path("id").asLong();
        String email = jdbc.queryForObject("SELECT user_email FROM users WHERE id=?", String.class, employeeId);
        // 메일이 나가는 쓰기는 요청 단계에서 막힌다.
        send(HttpMethod.POST, "/api/v1/users", token, EMPTY).andExpect(status().isForbidden());
        send(HttpMethod.POST, "/api/v1/users/" + employeeId + "/invitation", token, null).andExpect(status().isForbidden());
        // 로그인 전 공개 경로로 시연 계정의 아이디 찾기·비밀번호 재설정을 요청해도 메일 대상이 아니다.
        send(HttpMethod.POST, "/api/v1/auth/find-id/request", null, Map.of("name", "강태오", "email", email));
        send(HttpMethod.POST, "/api/v1/auth/password/reset/request", null, Map.of("email", email));
        Thread.sleep(500);
        // 서비스 계층에서도 한 번 더 막는다: 받는 사람이 .invalid이거나 시연 사용자의 요청 안이면 예외다.
        assertThatThrownBy(() -> mailService.sendFindIdMail(email, "x")).hasMessageContaining("시연");
        assertThatThrownBy(() -> mailService.sendInvitationMail(email, "x", "https://example.test")).hasMessageContaining("시연");
        assertThatThrownBy(() -> mailService.sendVerificationCodeMail(email, "123456")).hasMessageContaining("시연");
        var request = new org.springframework.mock.web.MockHttpServletRequest();
        com.minierp.backend.global.security.DemoRequest.mark(request, 1L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            assertThatThrownBy(() -> mailService.sendInvitationMail("real@example.test", "x", "https://example.test"))
                    .hasMessageContaining("시연");
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        System.out.println("DEMO_MAIL sent=0");
        // 운영 사용자의 메일은 그대로 나간다(막기가 운영에 번지지 않았다).
        mailService.sendFindIdMail("real@example.test", "abc");
        verify(mailSender).send(any(SimpleMailMessage.class));
    }

    @Test
    void writeLimitIs429AfterFiftyAllowedWritesAndPreviewsDoNotCount() throws Exception {
        var started = startOk("10.8.0.1");
        String token = started.path("accessToken").asText();
        for (int i = 0; i < 20; i++) {
            send(HttpMethod.POST, "/api/v1/approval-documents/line-preview", token, Map.of("formCode", "LEAVE"))
                    .andExpect(status().isOk());
        }
        send(HttpMethod.POST, "/api/v1/users", token, EMPTY).andExpect(status().isForbidden());
        for (int i = 0; i < 50; i++) {
            send(HttpMethod.POST, "/api/v1/notifications/read-all", token, null).andExpect(status().isOk());
        }
        var status = data(send(HttpMethod.GET, "/api/v1/demo/status", token, null));
        assertThat(status.path("writesRemaining").asInt()).isZero();
        var over = send(HttpMethod.POST, "/api/v1/notifications/read-all", token, null);
        over.andExpect(status().isTooManyRequests());
        assertThat(body(over).path("error").path("code").asText()).isEqualTo("DEMO_WRITE_LIMIT");
        // 조회와 시연 제어는 계속 쓸 수 있다.
        send(HttpMethod.GET, "/api/v1/home", token, null).andExpect(status().isOk());
        send(HttpMethod.POST, "/api/v1/demo/end", token, null).andExpect(status().isOk());
        System.out.println("DEMO_LIMIT writes=50 over=429");
    }

    @Test
    void ipLimitIs429OnTheSixthStartAndRejectedStartsCreateNoRows() throws Exception {
        for (int i = 0; i < 5; i++) {
            start("10.9.0.1").andExpect(status().isOk());
        }
        var sixth = start("10.9.0.1");
        sixth.andExpect(status().isTooManyRequests());
        assertThat(body(sixth).path("error").path("code").asText()).isEqualTo("DEMO_IP_LIMIT");
        assertThat(count("demo_sessions")).isEqualTo(5);
        start("10.9.0.2").andExpect(status().isOk());
        System.out.println("DEMO_LIMIT ip=5_per_hour sixth=429 other_ip=200");
    }

    @Test
    void capacityLimitIs429At21OpenSpacesAndFreesWhenOneEnds() throws Exception {
        List<String> tokens = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            tokens.add(startOk("10.10." + i + ".1").path("accessToken").asText());
        }
        var full = start("10.10.99.1");
        full.andExpect(status().isTooManyRequests());
        assertThat(body(full).path("error").path("code").asText()).isEqualTo("DEMO_CAPACITY_FULL");
        assertThat(body(full).path("error").path("message").asText()).startsWith("지금 시연하는 사람이 많아요");
        assertThat(count("demo_sessions")).isEqualTo(20);
        // 429로 거절된 시작은 그 IP의 시도 횟수를 쓰지 않는다.
        send(HttpMethod.POST, "/api/v1/demo/end", tokens.get(0), null).andExpect(status().isOk());
        start("10.10.99.1").andExpect(status().isOk());
        System.out.println("DEMO_LIMIT open=20 twenty_first=429 after_end=200");
    }

    @Test
    void expiredSessionTokenIs401EvenBeforeCleanup() throws Exception {
        var started = startOk("10.11.0.1");
        long session = sessionIdOf(started);
        String token = started.path("accessToken").asText();
        send(HttpMethod.GET, "/api/v1/me", token, null).andExpect(status().isOk());
        jdbc.update("UPDATE demo_sessions SET expires_at=? WHERE id=?",
                java.time.LocalDateTime.now(clock).minusMinutes(1), session);
        send(HttpMethod.GET, "/api/v1/me", token, null).andExpect(status().isUnauthorized());
        send(HttpMethod.GET, "/api/v1/demo/status", token, null).andExpect(status().isUnauthorized());
    }

    @Test
    void cleanupRemovesEverythingOfExpiredSpacesAndNothingElse() throws Exception {
        var a = startOk("10.12.0.1");
        var b = startOk("10.12.0.2");
        long sessionA = sessionIdOf(a);
        long sessionB = sessionIdOf(b);
        // 두 공간에서 같은 흐름을 한 번씩 한다: 출근, 휴가 상신과 승인, 업무 이동, 알림 읽음.
        for (var started : List.of(a, b)) {
            String employeeDemo = started.path("accessToken").asText();
            String leaderDemo = data(send(HttpMethod.POST, "/api/v1/demo/switch", employeeDemo, Map.of("role", "LEADER")))
                    .path("accessToken").asText();
            send(HttpMethod.POST, "/api/v1/attendance/clock-in", employeeDemo, null).andExpect(status().isOk());
            long doc = data(send(HttpMethod.POST, "/api/v1/approval-documents", employeeDemo, Map.of("formCode", "LEAVE", "title", "시연 휴가",
                    "body", leaveBody("ANNUAL", date.plusDays(7), date.plusDays(7))))).path("id").asLong();
            send(HttpMethod.POST, "/api/v1/approval-documents/" + doc + "/submit", employeeDemo, null).andExpect(status().is2xxSuccessful());
            send(HttpMethod.POST, "/api/v1/approval-documents/" + doc + "/approve", leaderDemo, Map.of("comment", "승인")).andExpect(status().is2xxSuccessful());
            long task = jdbc.queryForObject("SELECT t.id FROM tasks t JOIN projects p ON p.id=t.project_id WHERE p.demo_session_id=? AND t.task_status='TODO' ORDER BY t.task_no LIMIT 1", Long.class, sessionIdOf(started));
            send(HttpMethod.POST, "/api/v1/tasks/" + task + "/move", employeeDemo, Map.of("status", "DOING", "version", 0)).andExpect(status().isOk());
            // 임시 저장 문서와 회수한 문서도 하나씩 둔다(원장 해제·이력 행).
            long draft = data(send(HttpMethod.POST, "/api/v1/approval-documents", employeeDemo, Map.of("formCode", "GENERAL", "title", "품의", "body", Map.of("content", "내용")))).path("id").asLong();
            send(HttpMethod.POST, "/api/v1/approval-documents/" + draft + "/submit", employeeDemo, null).andExpect(status().is2xxSuccessful());
            send(HttpMethod.POST, "/api/v1/approval-documents/" + draft + "/withdraw", employeeDemo, null).andExpect(status().is2xxSuccessful());
        }
        // 운영 쪽 데이터도 하나씩 둔다.
        long opsProject = project(leader, 3);
        submittedLeaveAsOps();
        Map<String, Long> opsBefore = opsCounts();
        Map<String, Long> bBefore = spaceCounts(sessionB);
        Map<String, Long> aBefore = spaceCounts(sessionA);
        assertThat(aBefore.values().stream().mapToLong(Long::longValue).sum()).isGreaterThan(30);
        // 공간 A만 만료시킨다. B는 아직 쓰는 중이다.
        jdbc.update("UPDATE demo_sessions SET expires_at=? WHERE id=?", java.time.LocalDateTime.now(clock).minusMinutes(1), sessionA);
        var first = cleanup.runOnce();
        assertThat(first).isEqualTo(new DemoCleanupService.Result(1, 0));
        Map<String, Long> aAfter = spaceCounts(sessionA);
        for (var entry : aBefore.entrySet()) {
            System.out.printf("DEMO_CLEANUP table=%s before=%d after=%d%n", entry.getKey(), entry.getValue(), aAfter.get(entry.getKey()));
        }
        assertThat(aAfter.values()).allMatch(value -> value == 0L);
        assertThat(spaceCounts(sessionB)).isEqualTo(bBefore);
        assertThat(opsCounts()).isEqualTo(opsBefore);
        // 두 번 실행해도 같은 결과다.
        var second = cleanup.runOnce();
        assertThat(second).isEqualTo(new DemoCleanupService.Result(0, 0));
        assertThat(spaceCounts(sessionA).values()).allMatch(value -> value == 0L);
        assertThat(spaceCounts(sessionB)).isEqualTo(bBefore);
        assertThat(opsCounts()).isEqualTo(opsBefore);
        // 정리된 공간의 토큰은 401, 다른 공간은 계속 쓸 수 있다.
        send(HttpMethod.GET, "/api/v1/me", a.path("accessToken").asText(), null).andExpect(status().isUnauthorized());
        send(HttpMethod.GET, "/api/v1/me", b.path("accessToken").asText(), null).andExpect(status().isOk());
        // 끝내기를 누른 공간도 다음 정리에서 지워진다.
        send(HttpMethod.POST, "/api/v1/demo/end", b.path("accessToken").asText(), null).andExpect(status().isOk());
        assertThat(cleanup.runOnce()).isEqualTo(new DemoCleanupService.Result(1, 0));
        assertThat(spaceCounts(sessionB).values()).allMatch(value -> value == 0L);
        assertThat(opsCounts()).isEqualTo(opsBefore);
        assertThat(count("demo_sessions")).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM batch_runs WHERE job_name='DEMO_CLEANUP'", Long.class)).isEqualTo(2);
        System.out.printf("DEMO_CLEANUP idempotent_second_run=0 ops_rows_unchanged=%d%n", opsBefore.values().stream().mapToLong(Long::longValue).sum());
    }

    private void submittedLeaveAsOps() throws Exception {
        long id = draft("LEAVE", leaveBody("ANNUAL", start.plusDays(7), start.plusDays(7)));
        submit(id);
    }

    private long count(String tableAndWhere) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + tableAndWhere, Long.class);
    }

    private List<Long> allDemoUsers() {
        return jdbc.queryForList("SELECT id FROM users WHERE demo_session_id IS NOT NULL", Long.class);
    }

    private List<Long> ids(JsonNode array) {
        List<Long> result = new ArrayList<>();
        array.forEach(item -> result.add(item.path("id").asLong()));
        return result;
    }

    private List<Long> departmentIds(JsonNode node) {
        List<Long> result = new ArrayList<>();
        result.add(node.path("id").asLong());
        node.path("children").forEach(child -> result.addAll(departmentIds(child)));
        return result;
    }

    /** 시연 공간 하나에 묶인 행을 테이블별로 센다. 문서에 이어진 행은 사용자·문서·프로젝트로 찾는다. */
    private Map<String, Long> spaceCounts(long s) {
        String users = "(SELECT id FROM users WHERE demo_session_id=" + s + ")";
        String docs = "(SELECT id FROM approval_documents WHERE drafter_id IN " + users + ")";
        String tasks = "(SELECT t.id FROM tasks t JOIN projects p ON p.id=t.project_id WHERE p.demo_session_id=" + s + ")";
        Map<String, String> where = new LinkedHashMap<>();
        where.put("demo_sessions", "id=" + s);
        where.put("departments", "demo_session_id=" + s);
        where.put("users", "demo_session_id=" + s);
        where.put("user_roles", "user_id IN " + users);
        where.put("projects", "demo_session_id=" + s);
        where.put("project_members", "user_id IN " + users);
        where.put("tasks", "id IN " + tasks);
        where.put("task_assignments", "user_id IN " + users);
        where.put("task_histories", "task_id IN " + tasks + " OR actor_id IN " + users);
        where.put("attendances", "user_id IN " + users);
        where.put("approval_documents", "drafter_id IN " + users);
        where.put("approval_lines", "document_id IN " + docs + " OR approver_id IN " + users);
        where.put("approval_histories", "document_id IN " + docs + " OR actor_id IN " + users);
        where.put("leave_requests", "document_id IN " + docs);
        where.put("general_requests", "document_id IN " + docs);
        where.put("leave_ledger", "user_id IN " + users + " OR document_id IN " + docs);
        where.put("notifications", "user_id IN " + users + " OR document_id IN " + docs);
        Map<String, Long> result = new LinkedHashMap<>();
        where.forEach((table, condition) -> result.put(table, count(table + " WHERE " + condition)));
        return result;
    }

    /** 운영 쪽 행 수. 시연 공간이 아닌 모든 행이 정리 뒤에도 그대로여야 한다. */
    private Map<String, Long> opsCounts() {
        Map<String, Long> result = new LinkedHashMap<>();
        result.put("users", count("users WHERE demo_session_id IS NULL"));
        result.put("departments", count("departments WHERE demo_session_id IS NULL"));
        result.put("projects", count("projects WHERE demo_session_id IS NULL"));
        result.put("tasks", count("tasks t JOIN projects p ON p.id=t.project_id WHERE p.demo_session_id IS NULL"));
        result.put("approval_documents", count("approval_documents d JOIN users u ON u.id=d.drafter_id WHERE u.demo_session_id IS NULL"));
        result.put("approval_lines", count("approval_lines l JOIN users u ON u.id=l.approver_id WHERE u.demo_session_id IS NULL"));
        result.put("leave_ledger", count("leave_ledger l JOIN users u ON u.id=l.user_id WHERE u.demo_session_id IS NULL"));
        result.put("notifications", count("notifications n JOIN users u ON u.id=n.user_id WHERE u.demo_session_id IS NULL"));
        result.put("attendances", count("attendances a JOIN users u ON u.id=a.user_id WHERE u.demo_session_id IS NULL"));
        result.put("roles", count("roles"));
        result.put("approval_forms", count("approval_forms"));
        return result;
    }
}
