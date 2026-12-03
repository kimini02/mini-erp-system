package com.minierp.backend.domain.assistant.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.minierp.backend.domain.assistant.AssistantEnabled;
import com.minierp.backend.domain.leave.service.LeaveQueryService;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 내 올해 연차: 부여·사용·결재 중(예약)·사용 가능. 화면 GET /api/v1/leave/balance 와 같은 서비스를 부른다. */
@AssistantEnabled
@Component
@RequiredArgsConstructor
public class GetMyLeaveBalanceTool implements AssistantTool {
    public static final String NAME = "get_my_leave_balance";
    private final LeaveQueryService leave;

    @Override
    public ToolDefinition definition() {
        return new ToolDefinition(NAME,
                "질문한 사람 본인의 올해 연차 일수를 돌려준다: 부여(granted), 사용(used), 결재 중이라 묶인 일수(reserved), "
                        + "지금 쓸 수 있는 잔여(available). 단위는 일. 입력은 없다. 다른 사람의 연차는 조회할 수 없다.",
                Map.of(), List.of(), null, Visibility.SELF,
                List.of(new ScreenApi("GET", "/api/v1/leave/balance")));
    }

    @Override
    public ToolData run(JsonNode input) {
        var balance = leave.getBalance(null);
        var data = ToolInputs.map("year", balance.year(), "unit", "일",
                "granted", ToolInputs.days(balance.granted()), "used", ToolInputs.days(balance.used()),
                "reserved", ToolInputs.days(balance.reserved()), "available", ToolInputs.days(balance.available()));
        return new ToolData(data, 1, List.of(new ToolSource("/leaves", "내 연차")));
    }
}
