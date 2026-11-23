package com.minierp.backend.integration;

import com.minierp.backend.support.ApprovalApiTestSupport;
import com.minierp.backend.support.JdbcProbe;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

@Import(JdbcProbe.Configuration.class)
class M6InboxBadgeTest extends ApprovalApiTestSupport {
    @Test
    void badgeExecutesOnlyTheTodoCountQuery() throws Exception {
        submittedLeave();
        try (var trace = JdbcProbe.start()) {
            assertThat(data(getAs("/api/v1/approval-inbox/counts", leaderToken)))
                    .isEqualTo(mapper.createObjectNode().put("todo", 1));
            var inboxQueries = trace.queries.stream()
                    .map(query -> query.sql)
                    .filter(sql -> sql.contains("approval_documents") || sql.contains("approval_lines"))
                    .toList();
            assertThat(inboxQueries).singleElement().satisfies(sql -> {
                assertThat(sql).startsWith("select count(*) as todo")
                        .contains("d.status='in_progress'", "l.approver_id=?",
                                "l.status='pending'", "l.line_kind='approver'", "l.document_id=d.id")
                        .doesNotContain("'approved'", "'rejected'", "'reference'", "d.drafter_id");
            });
        }
    }
}
