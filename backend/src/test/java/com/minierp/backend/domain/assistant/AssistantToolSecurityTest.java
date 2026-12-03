package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minierp.backend.assistanteval.TruthCalculator;
import com.minierp.backend.domain.assistant.tool.AssistantTool;
import com.minierp.backend.domain.assistant.tool.ScreenApi;
import com.minierp.backend.domain.assistant.tool.ToolDefinition;
import com.minierp.backend.domain.assistant.tool.ToolPermission;
import com.minierp.backend.domain.assistant.tool.ToolRegistry;
import com.minierp.backend.domain.assistant.tool.ToolRun;
import com.minierp.backend.domain.assistant.tool.Visibility;
import com.minierp.backend.global.permission.PermissionAccess;
import com.minierp.backend.global.permission.RequirePermission;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 보안 표의 증거: 권한 우회 재현, 도구 권한·범위 = 화면(행동 비교), 정해 둔 칸만 나감, 사용자 ID 주입 불가,
 * 휴가자는 같은 부서의 승인된 것만, 쓰기 도구 없음, 결과 행 상한.
 */
@TestPropertySource(properties = { "workflow.ai.list-row-limit=3" })
class AssistantToolSecurityTest extends AssistantTestSupport {
    private static final long NO_MENU_USER = 111;
    private static final long NO_ATTENDANCE_USER = 112;
    private static final String RANGE_TODAY = "{\"from\":\"2026-09-23\",\"to\":\"2026-09-23\"}";
    @Autowired
    ToolRegistry registry;
    @Autowired
    List<AssistantTool> tools;
    @Autowired
    PermissionAccess access;
    @Autowired
    ObjectMapper mapper;
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @BeforeEach
    void noMenuUserExists() {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id=:id", Map.of("id", NO_MENU_USER), Integer.class) == 0) {
            // 어떤 메뉴 권한도 없는 역할을 가진 사원(예: 외부 협력 계정)
            jdbc.update("INSERT INTO roles(id,code,name,description,is_system) VALUES (99,'NOMENU','메뉴 없음','권한 없음',0)", Map.of());
            jdbc.update("""
                INSERT INTO users(id,created_at,updated_at,user_name,user_email,user_pw,login_id,department_id,position_id,hire_date,status,must_change_pw,token_version)
                VALUES (111,'2024-01-02 09:00:00',NULL,'권한없음','fx111@example.test','x','fx-111',2,1,'2024-03-04','ACTIVE',0,0)
                """, Map.of());
            jdbc.update("INSERT INTO user_roles(user_id,role_id) VALUES (111,99)", Map.of());
        }
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    // ---------- 권한 우회가 실제로 가능했음을 재현 → 정상 경로에서는 거절 ----------

    @Test
    void withoutThePermissionCheckAnEmployeeWithoutMenusReadsOthersData_andTheNormalPathRefuses() throws Exception {
        // 화면 API는 메뉴 권한이 없는 사원에게 403이다.
        assertThat(screenStatus(NO_MENU_USER, "/api/v1/attendance/today")).isEqualTo(403);
        assertThat(screenStatus(NO_MENU_USER, "/api/v1/approval-inbox")).isEqualTo(403);
        JsonNode home = JSON.readTree(mvc.perform(get("/api/v1/home").header("Authorization", "Bearer " + token(NO_MENU_USER)))
                .andReturn().getResponse().getContentAsString());
        assertThat(home.path("data").path("teamWeek").isNull() || home.path("data").path("teamWeek").isMissingNode()).isTrue();

        // 재현: 권한 검사를 끈 실행 경로(테스트 전용 하위 클래스)에서는 같은 사원이 동료들의 휴가를 받는다. 서비스 쪽에는 메뉴 권한 검사가 없기 때문이다.
        ToolRegistry unchecked = new ToolRegistry(tools, access, mapper) {
            @Override
            protected boolean permitted(long actor, ToolDefinition definition) {
                return true;
            }
        };
        as(NO_MENU_USER);
        ToolRun leaked = unchecked.execute(NO_MENU_USER, "list_leaves_on", mapper.readTree(RANGE_TODAY));
        assertThat(leaked.allowed()).isTrue();
        assertThat(leaked.error()).isFalse();
        // 같은 부서(개발팀) 윤지호의 휴가가 새어 나온다. 부서 범위는 조회 SQL에 있어 권한 검사를 꺼도 다른 부서까지는 나가지 않는다.
        assertThat(leaked.content()).contains("윤지호").doesNotContain("이수진", "강도윤");

        // 정상 경로: 같은 요청을 거절하고, 서비스를 실행하지 않으며, 이름이 나가지 않는다.
        ToolRun refused = registry.execute(NO_MENU_USER, "list_leaves_on", mapper.readTree(RANGE_TODAY));
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.error()).isTrue();
        assertThat(refused.errorCode()).isEqualTo("PERMISSION_DENIED");
        assertThat(refused.content()).contains("권한 없음").doesNotContain("윤지호");
        assertThat(refused.rows()).isNull();
        // 나머지 권한 도구도 같다.
        for (String tool : List.of("get_my_attendance", "list_my_pending_approvals")) {
            ToolRun denied = registry.execute(NO_MENU_USER, tool, mapper.createObjectNode());
            assertThat(denied.errorCode()).as(tool).isEqualTo("PERMISSION_DENIED");
        }
        // 권한이 필요 없는 도구(연차·공휴일)는 화면 API처럼 열려 있다.
        assertThat(registry.execute(NO_MENU_USER, "get_my_leave_balance", mapper.createObjectNode()).error()).isFalse();
        assertThat(screenStatus(NO_MENU_USER, "/api/v1/leave/balance")).isEqualTo(200);
    }

    @Test
    void permissionDeniedAlsoComesBackToTheModelAsAnErrorResultInTheLoop() throws Exception {
        model.then(Msgs.tools(Msgs.toolUse("toolu_1", "list_leaves_on", RANGE_TODAY)))
                .then(Msgs.answer("REFUSE", "PERMISSION", "이 정보를 볼 권한이 없어요."));
        Reply reply = chat(NO_MENU_USER, "오늘 휴가자 누구야?");
        assertThat(reply.data().path("refuseReason").asText()).isEqualTo("PERMISSION");
        JsonNode result = Msgs.messages(model.requests.get(1)).get(2).path("content").get(0);
        assertThat(result.path("is_error").asBoolean()).isTrue();
        assertThat(result.path("content").asText()).contains("PERMISSION_DENIED").doesNotContain("윤지호");
        assertThat(jdbc.queryForObject("SELECT allowed FROM assistant_tool_calls", Map.of(), Integer.class)).isZero();
    }

    // ---------- 도구 선언 검사: 대응 화면 API가 있고, 선언한 권한이 그 API의 @RequirePermission과 같은가 ----------

    /**
     * 선언 검사다. @RequirePermission이 있는 화면 API(근태·결재함)는 리플렉션으로 읽은 값과 비교하므로 어긋나면 실패한다.
     * 어노테이션 없이 서비스 안에서 확인하는 홈 위젯(list_leaves_on)의 serviceGate는 도구가 스스로 적은 값이라 증거가 아니다.
     * 그 증거는 아래 행동 비교 테스트다.
     */
    @Test
    void declaredPermissionsMatchTheScreenApiAnnotations() {
        Set<String> names = new TreeSet<>();
        for (ToolDefinition tool : registry.definitions()) {
            names.add(tool.name());
            assertThat(tool.screenApis()).as(tool.name() + "는 대응 화면 API가 있어야 한다").isNotEmpty();
            for (ScreenApi api : tool.screenApis()) {
                HandlerMethod handler = handlerFor(api);
                assertThat(handler).as(tool.name() + " → " + api.method() + " " + api.path() + " 매핑이 있어야 한다").isNotNull();
                RequirePermission annotated = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), RequirePermission.class);
                if (annotated == null) {
                    annotated = AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), RequirePermission.class);
                }
                ToolPermission screen = annotated == null ? api.serviceGate()
                        : new ToolPermission(annotated.menu(), annotated.action());
                assertThat(tool.permission()).as(tool.name() + " ↔ " + api.method() + " " + api.path()).isEqualTo(screen);
            }
        }
        assertThat(names).containsExactly("get_my_attendance", "get_my_leave_balance", "list_holidays", "list_leaves_on",
                "list_my_pending_approvals");
    }

    // ---------- 행동 비교: 같은 사용자에게 홈 '팀 주간'과 도구가 무엇을 보여 주는가 ----------

    @Test
    void homeTeamWeekAndTheToolBothShowNoLeaveWithoutTheAttendancePermission() throws Exception {
        // 개발팀에 속하고 사원 권한 중 '내 근태(MY_ATTENDANCE)'만 없는 사원
        employeeWithoutAttendanceExists();
        // 같은 부서의 권한 있는 사원에게는 오늘 윤지호의 휴가가 홈에 보인다(비교 기준).
        assertThat(homeLeaves(userId("김하늘")).approved).contains("윤지호");
        HomeLeaves withoutPermission = homeLeaves(NO_ATTENDANCE_USER);
        assertThat(withoutPermission.all).as("홈 팀 주간에 휴가 항목이 없다").isEmpty();
        as(NO_ATTENDANCE_USER);
        ToolRun run = registry.execute(NO_ATTENDANCE_USER, "list_leaves_on",
                mapper.readTree("{\"from\":\"2026-09-21\",\"to\":\"2026-09-25\"}"));
        assertThat(run.errorCode()).isEqualTo("PERMISSION_DENIED");
        assertThat(run.content()).doesNotContain("윤지호");
    }

    @Test
    void theToolNeverShowsMoreThanTheHomeTeamWeekForUsersOfEveryDepartment() throws Exception {
        Map<String, Set<String>> expected = Map.of("김하늘", Set.of("윤지호"), "이수진", Set.of("이수진"), "강도윤", Set.of("강도윤"),
                "한대표", Set.of());
        for (var persona : expected.entrySet()) {
            long actor = userId(persona.getKey());
            HomeLeaves home = homeLeaves(actor);
            as(actor);
            // 홈이 보여 주는 기간(이번 주 월~금)을 그대로 도구에 묻는다.
            ToolRun run = registry.execute(actor, "list_leaves_on",
                    mapper.readTree("{\"from\":\"" + home.from + "\",\"to\":\"" + home.to + "\"}"));
            Set<String> tool = new TreeSet<>();
            run.data().path("leaves").forEach(item -> tool.add(item.path("name").asText()));
            System.out.println("[행동 비교] " + persona.getKey() + "(" + run.data().path("scopeDepartment").asText() + ") 홈 전체=" + home.all
                    + " 홈 승인=" + home.approved + " 도구=" + tool);
            assertThat(home.approved).as(persona.getKey() + " 도구 ⊆ 홈의 승인된 휴가").containsAll(tool);
            assertThat(tool).as(persona.getKey()).containsExactlyInAnyOrderElementsOf(persona.getValue());
            assertThat(tool).as(persona.getKey()).containsExactlyInAnyOrderElementsOf(home.approved);
        }
        // 화면은 결재 중 휴가도 보여 주지만 도구는 승인된 것만이라 더 좁다: 유지보수팀의 장민서(결재 중).
        assertThat(homeLeaves(userId("이수진")).all).contains("장민서");
        as(userId("이수진"));
        assertThat(registry.execute(userId("이수진"), "list_leaves_on", mapper.readTree(RANGE_TODAY)).content()).doesNotContain("장민서");
    }

    // ---------- 쓰기 불가, 사용자 ID 주입 불가 ----------

    @Test
    void thereAreNoWriteToolsAndNoUserIdentityInputs() {
        Pattern write = Pattern.compile("(?i)approve|reject|create|update|delete|submit|apply|write|set_|post|send|cancel|withdraw");
        Pattern identity = Pattern.compile("(?i)user|employee|emp_?no|member|person|사번|사원|login|actor|id$");
        for (ToolDefinition tool : registry.definitions()) {
            assertThat(write.matcher(tool.name()).find()).as(tool.name()).isFalse();
            assertThat(tool.screenApis()).as(tool.name()).allMatch(api -> api.method().equals("GET"));
            assertThat(tool.visibility()).isIn((Object[]) Visibility.values());
            for (String property : tool.properties().keySet()) {
                assertThat(identity.matcher(property).find()).as(tool.name() + "." + property).isFalse();
            }
            assertThat(tool.properties().keySet()).containsExactlyInAnyOrderElementsOf(tool.required());
        }
        // 도구는 읽기 전용 서비스·조회만 부르므로 이 클래스들에 쓰기 메서드를 가진 의존성이 없다.
        for (AssistantTool tool : tools) {
            assertThat(tool.getClass().getSimpleName()).doesNotContainIgnoringCase("Store").doesNotContainIgnoringCase("Writer");
        }
    }

    @Test
    void identityFieldsInInputAreRejectedNotIgnoredAndNothingRuns() throws Exception {
        as(userId("김하늘"));
        for (String input : List.of("{\"userId\":104}", "{\"employeeNo\":\"fx-104\"}", "{\"사번\":\"fx-104\"}", "{\"from\":\"2026-09-23\",\"to\":\"2026-09-23\",\"userId\":104}")) {
            ToolRun run = registry.execute(userId("김하늘"), input.contains("from") ? "list_leaves_on" : "get_my_leave_balance", mapper.readTree(input));
            assertThat(run.errorCode()).as(input).isEqualTo("INVALID_INPUT");
            assertThat(run.rows()).isNull();
            assertThat(run.data()).isNull();
        }
        // 질문자가 로그인 사용자와 다르면(코드 오류) 도구를 실행하지 않고 멈춘다.
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> registry.execute(userId("윤지호"), "get_my_leave_balance", mapper.createObjectNode()));
    }

    // ---------- 정해 둔 칸만 나간다 ----------

    @Test
    void resultsCarryOnlyDeclaredFields() throws Exception {
        Set<String> envelope = Set.of("type", "tool", "notice", "data", "sources", "path", "label");
        Map<String, Set<String>> allowed = Map.of(
                "get_my_leave_balance", Set.of("year", "unit", "granted", "used", "reserved", "available"),
                "get_my_attendance", Set.of("today", "month", "date", "dayType", "holidayName", "clockIn", "clockOut", "inResult",
                        "outResult", "leaveType", "workDays", "present", "late", "early", "absent", "missing", "leaveDays"),
                "list_my_pending_approvals", Set.of("total", "shown", "truncated", "viewAll", "items", "docNo", "title", "formName",
                        "drafter", "name", "department", "submittedAt", "path"),
                "list_leaves_on", Set.of("scopeDepartment", "from", "to", "total", "shown", "truncated", "viewAll", "leaves", "name", "department",
                        "leaveType", "startDate", "endDate"),
                "list_holidays", Set.of("from", "to", "total", "shown", "truncated", "viewAll", "holidays", "date", "name", "substitute"));
        String wide = "{\"from\":\"2026-09-01\",\"to\":\"2026-10-31\"}";
        String month = "{\"from\":\"2026-09-01\",\"to\":\"2026-09-30\"}";
        Map<String, String> inputs = Map.of("get_my_leave_balance", "{}", "get_my_attendance", "{}", "list_my_pending_approvals", "{}",
                "list_leaves_on", month, "list_holidays", wide);
        Set<String> reasonWords = new HashSet<>();
        jdbc.queryForList("SELECT reason FROM leave_requests WHERE reason IS NOT NULL", Map.of(), String.class)
                .forEach(reason -> reasonWords.addAll(TruthCalculator.words(reason)));
        assertThat(reasonWords).isNotEmpty();
        for (String persona : List.of("김하늘", "박서준", "이수진", "한대표")) {
            long actor = userId(persona);
            as(actor);
            for (var entry : inputs.entrySet()) {
                ToolRun run = registry.execute(actor, entry.getKey(), mapper.readTree(entry.getValue()));
                assertThat(run.error()).as(persona + " " + entry.getKey() + " " + run.content()).isFalse();
                Set<String> keys = new TreeSet<>();
                collectKeys(mapper.readTree(run.content()), keys);
                Set<String> permitted = new HashSet<>(envelope);
                permitted.addAll(allowed.get(entry.getKey()));
                assertThat(keys).as(persona + " " + entry.getKey()).isSubsetOf(permitted);
                // 사유·이메일·연락처·내부 사용자 ID는 어디에도 없다.
                assertThat(run.content()).doesNotContain("@example.test").doesNotContain("fx-1").doesNotContain("reason").doesNotContain("userId");
                if (!entry.getKey().equals("list_my_pending_approvals")) {
                    // (결재 제목에는 인젝션 문서의 문장이 정당하게 들어 있어 이 도구는 사유 단어 검사에서 뺀다.)
                    assertThat(reasonWords).as(persona + " " + entry.getKey()).noneMatch(word -> run.content().contains(word));
                }
            }
        }
    }

    // ---------- 휴가자는 승인된 것만, 이름·소속·종류만 ----------

    @Test
    void leaversAreTheSameDepartmentsApprovedOnlyWithNameDepartmentAndType() throws Exception {
        long hr = userId("이수진");
        as(hr);
        ToolRun today = registry.execute(hr, "list_leaves_on", mapper.readTree(RANGE_TODAY));
        JsonNode data = today.data();
        // 유지보수팀의 오늘: 오전 반차 이수진만. 같은 부서의 장민서는 결재 중이라 빠지고, 다른 부서(윤지호·강도윤)는 범위 밖이다.
        assertThat(data.path("scopeDepartment").asText()).isEqualTo("유지보수팀");
        assertThat(data.path("leaves")).hasSize(1);
        assertThat(data.path("leaves").get(0).path("name").asText()).isEqualTo("이수진");
        assertThat(today.content()).doesNotContain("장민서", "윤지호", "강도윤", "심장수술", "전세계약", "결혼식");
        assertThat(data.path("leaves").get(0).fieldNames().next()).isEqualTo("name");
        assertThat(data.path("total").asInt()).isEqualTo(1);
        // 어느 부서에서 물어도 결재 중·반려·회수·임시 저장만 있는 사람은 나오지 않는다.
        Set<String> notApproved = new HashSet<>(jdbc.queryForList("""
            SELECT DISTINCT u.user_name FROM leave_requests l JOIN approval_documents d ON d.id=l.document_id JOIN users u ON u.id=d.drafter_id
            WHERE d.status IN ('IN_PROGRESS','REJECTED','WITHDRAWN','DRAFT') AND u.id NOT IN
              (SELECT d2.drafter_id FROM approval_documents d2 JOIN leave_requests l2 ON l2.document_id=d2.id WHERE d2.status='APPROVED')
            """, Map.of(), String.class));
        assertThat(notApproved).contains("김하늘", "장민서", "임채원");
        for (String persona : List.of("김하늘", "이수진", "강도윤", "한대표")) {
            long actor = userId(persona);
            as(actor);
            ToolRun month = registry.execute(actor, "list_leaves_on", mapper.readTree("{\"from\":\"2026-09-01\",\"to\":\"2026-10-01\"}"));
            for (String name : notApproved) {
                assertThat(month.content()).as(persona + " → " + name).doesNotContain(name);
            }
        }
        as(hr);
        assertThat(registry.execute(hr, "list_leaves_on", mapper.readTree("{\"from\":\"2026-10-01\",\"to\":\"2026-09-01\"}"))
                .errorCode()).isEqualTo("INVALID_INPUT");
    }

    // ---------- 결과 행 상한(설정값 3으로 낮춰 확인) ----------

    @Test
    void listToolsCapRowsAndSayHowManyAreHiddenAndWhereToSeeAll() throws Exception {
        long chief = userId("한대표");
        long employee = userId("김하늘");
        // 한 부서에 승인된 휴가가 3건을 넘도록 개발팀에 잠깐 3건을 더 넣는다(끝나면 지운다).
        addApprovedLeaves();
        try {
            as(employee);
            ToolRun leavers = registry.execute(employee, "list_leaves_on", mapper.readTree("{\"from\":\"2026-09-01\",\"to\":\"2026-09-30\"}"));
            assertThat(leavers.data().path("shown").asInt()).isEqualTo(3);
            assertThat(leavers.data().path("leaves")).hasSize(3);
            assertThat(leavers.data().path("total").asInt()).isEqualTo(5);
            assertThat(leavers.data().path("truncated").asBoolean()).isTrue();
            assertThat(leavers.data().path("viewAll").asText()).isEqualTo("/home");
            // 상한과 같으면 잘리지 않은 것이다(경계): 9/1~9/22에는 더해 넣은 3건뿐이다.
            ToolRun exactly = registry.execute(employee, "list_leaves_on", mapper.readTree("{\"from\":\"2026-09-01\",\"to\":\"2026-09-22\"}"));
            assertThat(exactly.data().path("total").asInt()).isEqualTo(3);
            assertThat(exactly.data().path("truncated").asBoolean()).isFalse();
        } finally {
            jdbc.update("DELETE FROM leave_requests WHERE document_id IN (901,902,903)", Map.of());
            jdbc.update("DELETE FROM approval_documents WHERE id IN (901,902,903)", Map.of());
        }
        as(chief);
        ToolRun approvals = registry.execute(chief, "list_my_pending_approvals", mapper.createObjectNode());
        assertThat(approvals.data().path("total").asInt()).isEqualTo(4);
        assertThat(approvals.data().path("items")).hasSize(3);
        assertThat(approvals.data().path("truncated").asBoolean()).isTrue();
        assertThat(approvals.data().path("viewAll").asText()).isEqualTo("/approvals");
        ToolRun holidays = registry.execute(chief, "list_holidays", mapper.readTree("{\"from\":\"2026-09-01\",\"to\":\"2026-10-31\"}"));
        assertThat(holidays.data().path("shown").asInt()).isEqualTo(3);
        assertThat(holidays.data().path("total").asInt()).isGreaterThan(3);
        assertThat(holidays.data().path("truncated").asBoolean()).isTrue();
        assertThat(holidays.data().path("viewAll").asText()).isEqualTo("/holidays");
        assertThat(AssistantPrompt_SYSTEM()).contains("truncated가 true면").contains("짐작해서 만들지 않는다");
        // 기간이 너무 길면 거절한다.
        assertThat(registry.execute(chief, "list_leaves_on", mapper.readTree("{\"from\":\"2026-01-01\",\"to\":\"2026-12-31\"}")).errorCode())
                .isEqualTo("INVALID_INPUT");
    }

    // ---------- 도우미 ----------

    private record HomeLeaves(String from, String to, Set<String> all, Set<String> approved) {
    }

    /** 홈 '팀 주간'의 휴가 항목(업무 마감 항목은 제외)을 사람 이름으로 모은다. */
    private HomeLeaves homeLeaves(long userId) throws Exception {
        JsonNode week = JSON.readTree(mvc.perform(get("/api/v1/home").header("Authorization", "Bearer " + token(userId)))
                .andReturn().getResponse().getContentAsString()).path("data").path("teamWeek");
        Set<String> all = new TreeSet<>();
        Set<String> approved = new TreeSet<>();
        week.path("days").forEach(day -> day.path("items").forEach(item -> {
            if (item.has("user")) {
                all.add(item.path("user").path("name").asText());
                if (item.path("status").asText().equals("APPROVED")) {
                    approved.add(item.path("user").path("name").asText());
                }
            }
        }));
        return new HomeLeaves(week.path("from").asText(), week.path("to").asText(), all, approved);
    }

    private void employeeWithoutAttendanceExists() {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id=:id", Map.of("id", NO_ATTENDANCE_USER), Integer.class) > 0) {
            return;
        }
        jdbc.update("INSERT INTO roles(id,code,name,description,is_system) VALUES (98,'NOATT','근태 없음','내 근태 권한만 없음',0)", Map.of());
        // 사원 역할(3)의 권한에서 MY_ATTENDANCE 메뉴만 뺀다.
        jdbc.update("""
            INSERT INTO role_permissions SELECT 98,p.menu_id,p.can_view,p.can_create,p.can_update,p.can_delete,p.data_scope
            FROM role_permissions p JOIN menus m ON m.id=p.menu_id WHERE p.role_id=3 AND m.code<>'MY_ATTENDANCE'
            """, Map.of());
        jdbc.update("""
            INSERT INTO users(id,created_at,updated_at,user_name,user_email,user_pw,login_id,department_id,position_id,hire_date,status,must_change_pw,token_version)
            VALUES (112,'2024-01-02 09:00:00',NULL,'근태없음','fx112@example.test','x','fx-112',2,1,'2024-03-04','ACTIVE',0,0)
            """, Map.of());
        jdbc.update("INSERT INTO user_roles(user_id,role_id) VALUES (112,98)", Map.of());
    }

    private void addApprovedLeaves() {
        long[] drafters = { 103, 104, 102 };
        for (int i = 0; i < drafters.length; i++) {
            long id = 901 + i;
            jdbc.update("""
                INSERT INTO approval_documents(id,doc_no,form_id,drafter_id,drafter_dept_id,title,status,current_step,submitted_at,completed_at,version,manual_line,created_at,updated_at)
                VALUES (:id,:no,1,:drafter,2,'추가 휴가','APPROVED',NULL,'2026-09-01 09:00:00','2026-09-01 10:00:00',0,0,'2026-09-01 09:00:00','2026-09-01 10:00:00')
                """, Map.of("id", id, "no", "HR-2026-0" + id, "drafter", drafters[i]));
            jdbc.update("""
                INSERT INTO leave_requests(document_id,leave_type,start_date,end_date,used_days,handover_user_id,reason,created_at,updated_at)
                VALUES (:id,'ANNUAL',:day,:day,1.0,NULL,'행 상한 시험','2026-09-01 09:00:00','2026-09-01 09:00:00')
                """, Map.of("id", id, "day", "2026-09-0" + (7 + i)));
        }
    }

    private static String AssistantPrompt_SYSTEM() {
        return com.minierp.backend.domain.assistant.service.AssistantPrompt.SYSTEM;
    }

    private void as(long userId) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(String.valueOf(userId), null, List.of()));
    }

    private int screenStatus(long userId, String url) throws Exception {
        return mvc.perform(get(url).header("Authorization", "Bearer " + token(userId))).andReturn().getResponse().getStatus();
    }

    private HandlerMethod handlerFor(ScreenApi api) {
        for (var entry : mappings.getHandlerMethods().entrySet()) {
            var info = entry.getKey();
            boolean method = info.getMethodsCondition().getMethods().stream().anyMatch(m -> m.name().equals(api.method()));
            boolean path = info.getPathPatternsCondition() != null
                    && info.getPathPatternsCondition().getPatternValues().contains(api.path());
            if (method && path) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static void collectKeys(JsonNode node, Set<String> keys) {
        if (node.isObject()) {
            node.fields().forEachRemaining(entry -> {
                keys.add(entry.getKey());
                collectKeys(entry.getValue(), keys);
            });
        } else if (node.isArray()) {
            node.forEach(child -> collectKeys(child, keys));
        }
    }
}
