package com.minierp.backend.integration;

import com.minierp.backend.support.ApprovalApiTestSupport;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

public class M2InboxTest extends ApprovalApiTestSupport {
    @Test
    void allTabsAndCountsFollowDocumentMembershipAndState() throws Exception {
        jdbc.update(
                "INSERT INTO approval_form_steps(form_id,step_order,line_kind,approver_type,user_id) VALUES(1,2,'APPROVER','USER',?),(1,3,'REFERENCE','USER',?)",
                chief.getId(), outsider.getId());
        long id = submittedLeave();
        var todo = data(getAs("/api/v1/approval-inbox?box=todo", leaderToken));
        var row = todo.path("content").get(0);
        assertThat(row.path("id").asLong()).isEqualTo(id);
        assertThat(row.path("formCode").asText()).isEqualTo("LEAVE");
        assertThat(row.path("formName").asText()).isEqualTo("휴가");
        assertThat(row.path("updatedAt").asText()).doesNotContain("Z", "+");
        assertThat(row.path("steps").toString()).isEqualTo("[\"DONE\",\"CURRENT\",\"TODO\"]");
        assertThat(data(getAs("/api/v1/approval-inbox?box=todo", outsideToken)).path("content").size()).isZero();
        assertThat(data(getAs("/api/v1/approval-inbox?box=reference", outsideToken)).path("content").size())
                .isEqualTo(1);
        assertTodoCount(leaderToken, 1);
        assertTodoCount(outsideToken, 0);
        data(postAs("/api/v1/approval-documents/" + id + "/approve", leaderToken, null));
        assertTodoCount(leaderToken, 0);
        assertTodoCount(chiefToken, 1);
        data(postAs("/api/v1/approval-documents/" + id + "/reject", chiefToken, Map.of("comment", "반려")));
        assertTodoCount(leaderToken, 0);
        assertTodoCount(chiefToken, 0);
        assertTodoCount(outsideToken, 0);
        long older = draft("GENERAL", Map.of("content", "예전"));
        long newer = draft("GENERAL", Map.of("content", "최근"));
        jdbc.update("UPDATE approval_documents SET updated_at=DATE_ADD(updated_at,INTERVAL 1 HOUR) WHERE id=?", older);
        var drafts = data(getAs("/api/v1/approval-inbox?box=drafts", employeeToken));
        assertThat(drafts.path("content").get(0).path("id").asLong()).isEqualTo(older);
        assertThat(drafts.path("page").path("totalElements").asInt()).isEqualTo(2);
        assertThat(
                data(getAs("/api/v1/approval-inbox?box=mine&formCode=OVERTIME", employeeToken)).path("content").size())
                .isZero();
        getAs("/api/v1/approval-inbox?box=unknown", employeeToken).andExpect(status().isBadRequest());
    }

    private void assertTodoCount(String token, int expected) throws Exception {
        assertThat(data(getAs("/api/v1/approval-inbox/counts", token)))
                .isEqualTo(mapper.createObjectNode().put("todo", expected));
    }
}
