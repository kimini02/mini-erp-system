package com.minierp.backend.domain.assistant.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.minierp.backend.domain.assistant.AssistantEnabled;
import com.minierp.backend.domain.assistant.AssistantProperties;
import com.minierp.backend.domain.org.repository.OrgQueries;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 기간 안의 공휴일. 화면 GET /api/v1/holidays 와 같은 테이블(holidays)을 읽는다. 전 직원에게 공개된 정보다. */
@AssistantEnabled
@Component
@RequiredArgsConstructor
public class ListHolidaysTool implements AssistantTool {
    public static final String NAME = "list_holidays";
    private static final int MAX_DAYS = 366;
    private final OrgQueries org;
    private final AssistantProperties properties;

    @Override
    public ToolDefinition definition() {
        return new ToolDefinition(NAME,
                "from~to(양 끝 포함) 기간의 공휴일을 날짜순으로 최대 " + properties.getListRowLimit() + "건 돌려준다. 각 항목은 날짜(date), 이름(name), 대체 공휴일 여부(substitute). "
                        + "total은 전체 건수, truncated가 true면 일부만 보인 것이다. 기간은 최대 366일. 날짜는 YYYY-MM-DD.",
                Map.of("from", Map.of("type", "string", "format", "date", "description", "시작일(포함), YYYY-MM-DD"),
                        "to", Map.of("type", "string", "format", "date", "description", "종료일(포함), YYYY-MM-DD")),
                List.of("from", "to"), null, Visibility.PUBLIC_ALL,
                List.of(new ScreenApi("GET", "/api/v1/holidays")));
    }

    @Override
    public ToolData run(JsonNode input) {
        LocalDate[] range = ToolInputs.range(input, MAX_DAYS);
        List<Object> items = new ArrayList<>();
        // OrgQueries.findHolidays의 끝 날짜는 포함하지 않으므로 하루 더한다.
        var rows = org.findHolidays(range[0], range[1].plusDays(1));
        for (var row : rows.stream().limit(properties.getListRowLimit()).toList()) {
            items.add(ToolInputs.map("date", row.get("date").toString(), "name", row.get("name"),
                    "substitute", Boolean.TRUE.equals(row.get("substitute")) || Integer.valueOf(1).equals(row.get("substitute"))));
        }
        var data = ToolInputs.map("from", range[0].toString(), "to", range[1].toString(), "total", rows.size(),
                "shown", items.size(), "truncated", rows.size() > items.size(), "viewAll", "/holidays", "holidays", items);
        return new ToolData(data, items.size(), List.of(new ToolSource("/holidays", "공휴일")));
    }
}
