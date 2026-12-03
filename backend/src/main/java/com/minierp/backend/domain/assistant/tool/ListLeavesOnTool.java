package com.minierp.backend.domain.assistant.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.minierp.backend.domain.assistant.AssistantEnabled;
import com.minierp.backend.domain.assistant.AssistantProperties;
import com.minierp.backend.domain.assistant.repository.AssistantQueries;
import com.minierp.backend.global.permission.Action;
import com.minierp.backend.global.permission.PermissionAccess;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 기간별 휴가자: <b>질문한 사람과 같은 부서</b>의 승인된 휴가만, 이름·소속·휴가 종류만. 사유와 결재 중 신청은 어떤 질문자에게도 내지 않는다(결정 D7).
 * 대응 화면은 홈의 '팀 주간' 위젯(GET /api/v1/home)이고 부서 범위가 같다(홈은 결재 중도 보여 주므로 도구가 화면보다 좁다).
 * 전사 휴가자를 보여 주는 화면이 없어서, AI도 화면보다 넓게 보여 주지 않는다(사용자 결정).
 */
@AssistantEnabled
@Component
@RequiredArgsConstructor
public class ListLeavesOnTool implements AssistantTool {
    public static final String NAME = "list_leaves_on";
    private static final int MAX_DAYS = 31;
    private static final Map<String, String> TYPE_LABELS = Map.of("ANNUAL", "연차", "HALF_AM", "오전 반차",
            "HALF_PM", "오후 반차", "SICK", "병가", "FAMILY", "경조");
    private final AssistantQueries queries;
    private final PermissionAccess access;
    private final AssistantProperties properties;

    @Override
    public ToolDefinition definition() {
        ToolPermission view = new ToolPermission("MY_ATTENDANCE", Action.VIEW);
        return new ToolDefinition(NAME,
                "from~to(양 끝 포함) 기간에 승인된 휴가가 있는 직원을, 질문한 사람과 같은 부서(하위 부서 제외) 안에서 최대 " + properties.getListRowLimit()
                        + "건 돌려준다. 다른 부서의 휴가는 조회할 수 없다(scopeDepartment가 조회한 부서). total은 전체 건수, truncated가 true면 일부만 보인 것. "
                        + "각 항목은 이름(name), 소속(department), 휴가 종류(leaveType: 연차·오전 반차·오후 반차·병가·경조), 시작일·종료일. "
                        + "결재 중이거나 반려된 신청은 없고, 휴가 사유는 이 도구로 알 수 없다. 기간은 최대 31일. "
                        + "목록에 없는 사람은 '이 부서의 승인된 휴가자가 아님'일 뿐이며 다른 부서 사람이면 휴가 여부를 알 수 없다.",
                Map.of("from", Map.of("type", "string", "format", "date", "description", "시작일(포함), YYYY-MM-DD"),
                        "to", Map.of("type", "string", "format", "date", "description", "종료일(포함), YYYY-MM-DD")),
                List.of("from", "to"), view, Visibility.SCOPED,
                List.of(new ScreenApi("GET", "/api/v1/home", view)));
    }

    @Override
    public ToolData run(JsonNode input) {
        LocalDate[] range = ToolInputs.range(input, MAX_DAYS);
        var found = queries.findApprovedLeaves(access.actor(), range[0], range[1], properties.getListRowLimit());
        List<Object> items = new ArrayList<>();
        for (var row : found.rows()) {
            items.add(ToolInputs.map("name", row.get("name"), "department", row.get("department"),
                    "leaveType", TYPE_LABELS.getOrDefault((String) row.get("leave_type"), (String) row.get("leave_type")),
                    "startDate", row.get("start_date").toString(), "endDate", row.get("end_date").toString()));
        }
        var data = ToolInputs.map("scopeDepartment", found.department(), "from", range[0].toString(), "to", range[1].toString(),
                "total", found.total(),
                "shown", items.size(), "truncated", found.total() > items.size(), "viewAll", "/home", "leaves", items);
        return new ToolData(data, items.size(), List.of(new ToolSource("/home", "홈 팀 주간")));
    }
}
