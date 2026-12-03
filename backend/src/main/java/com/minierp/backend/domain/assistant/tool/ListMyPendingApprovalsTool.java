package com.minierp.backend.domain.assistant.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.minierp.backend.domain.approval.dto.ApprovalInboxItemResponseDto;
import com.minierp.backend.domain.approval.service.InboxService;
import com.minierp.backend.domain.assistant.AssistantEnabled;
import com.minierp.backend.domain.assistant.AssistantProperties;
import com.minierp.backend.global.permission.Action;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 내가 결재할 차례인 문서(결재함 '대기'). 화면 GET /api/v1/approval-inbox?box=todo 와 같은 서비스를 부른다. */
@AssistantEnabled
@Component
@RequiredArgsConstructor
public class ListMyPendingApprovalsTool implements AssistantTool {
    public static final String NAME = "list_my_pending_approvals";
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final InboxService inbox;
    private final AssistantProperties properties;

    @Override
    public ToolDefinition definition() {
        ToolPermission view = new ToolPermission("APPROVAL_INBOX", Action.VIEW);
        return new ToolDefinition(NAME,
                "질문한 사람이 지금 결재할 차례인 문서를 최근 제출순으로 최대 " + limit() + "건 돌려준다. total은 전체 건수, truncated가 true면 일부만 보인 것이고 전체는 viewAll 화면에서 본다. "
                        + "각 문서는 문서번호(docNo), 제목(title), 양식(formName), 올린 사람(drafter), 제출 시각(submittedAt), 화면 경로(path)를 가진다. "
                        + "참조로만 걸린 문서나 다른 사람의 결재함은 포함하지 않는다. 입력은 없다. 승인·반려는 할 수 없다.",
                Map.of(), List.of(), view, Visibility.SELF,
                List.of(new ScreenApi("GET", "/api/v1/approval-inbox")));
    }

    /** 결재함 화면 API의 페이지 크기 상한(100)을 넘지 않게 한다. */
    private int limit() {
        return Math.max(1, Math.min(properties.getListRowLimit(), 100));
    }

    @Override
    public ToolData run(JsonNode input) {
        var page = inbox.getInboxDocuments("todo", null, null, 0, limit());
        List<Object> items = new ArrayList<>();
        List<ToolSource> sources = new ArrayList<>();
        sources.add(new ToolSource("/approvals", "결재함"));
        for (ApprovalInboxItemResponseDto document : page.content()) {
            String path = "/approvals/" + document.id();
            sources.add(new ToolSource(path, document.docNo()));
            items.add(ToolInputs.map("docNo", document.docNo(), "title", document.title(), "formName", document.formName(),
                    "drafter", ToolInputs.map("name", document.drafter().name(), "title", document.drafter().title(),
                            "department", document.drafter().department()),
                    "submittedAt", document.submittedAt() == null ? null : document.submittedAt().format(DATE_TIME),
                    "path", path));
        }
        long total = page.page().totalElements();
        var data = ToolInputs.map("total", total, "shown", items.size(), "truncated", total > items.size(), "viewAll", "/approvals",
                "items", items);
        return new ToolData(data, items.size(), sources);
    }
}
