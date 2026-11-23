package com.minierp.backend.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.minierp.backend.support.ApprovalApiTestSupport;
import com.minierp.backend.support.JdbcProbe;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(JdbcProbe.Configuration.class)
class M6InboxQ2Test extends ApprovalApiTestSupport {
    @Test
    void documentNumberBranchRespectsEachBoxMembershipAndReferenceScope() throws Exception {
        jdbc.update("""
                INSERT INTO approval_form_steps(form_id,step_order,line_kind,approver_type,user_id)
                VALUES(3,2,'REFERENCE','USER',?)
                """, outsider.getId());
        long id = draft("GENERAL", Map.of("content", "test"));
        String number = submit(id).path("docNo").asText();
        String prefix = number.substring(0, number.length() - 1);
        String url = "/api/v1/approval-inbox?box=";
        assertThat(ids(data(getAs(url + "todo&q=" + prefix, leaderToken)))).containsExactly(id);
        assertThat(ids(data(getAs(url + "todo&q=" + prefix, outsideToken)))).isEmpty();
        for (String box : List.of("todo", "done", "in-progress", "mine", "drafts", "reference")) {
            for (String q : List.of("", "&q=" + prefix, "&q=" + number)) {
                assertThat(ids(data(getAs(url + box + q, chiefToken)))).isEmpty();
            }
        }
        assertThat(ids(data(getAs(url + "reference&q=" + number, outsideToken)))).containsExactly(id);
        data(postAs("/api/v1/approval-documents/" + id + "/approve", leaderToken, null));
        assertThat(ids(data(getAs(url + "done&q=" + number, outsideToken)))).isEmpty();
        assertThat(ids(data(getAs(url + "done&q=" + number, chiefToken)))).isEmpty();
        try (var trace = JdbcProbe.start()) {
            assertThat(ids(data(getAs(url + "done&q=" + prefix, leaderToken)))).containsExactly(id);
            assertThat(inboxQueries(trace)).isEqualTo(3);
            assertThat(trace.queries).anyMatch(query -> query.sql.contains("d.doc_no like ? escape '!'")
                    && !query.sql.contains("d.title like"));
        }
        try (var trace = JdbcProbe.start()) {
            assertThat(ids(data(getAs(url + "done&q=" + number, outsideToken)))).isEmpty();
            assertThat(inboxQueries(trace)).isEqualTo(2);
        }
    }

    @Test
    void titleOnlyDocumentNumberDropsOutButNonNumberSearchKeepsOldMeaning() throws Exception {
        long matchesNumber = approved();
        long matchesTitle = approved();
        String number = jdbc.queryForObject("SELECT doc_no FROM approval_documents WHERE id=?", String.class, matchesNumber);
        jdbc.update("UPDATE approval_documents SET doc_no='GN-2099-9999',title=? WHERE id=?",
                "노트북 구매 " + number, matchesTitle);
        jdbc.update("UPDATE approval_documents SET title='노트북 수리' WHERE id=?", matchesNumber);
        String url = "/api/v1/approval-inbox?box=done&q=";
        assertThat(ids(data(getAs(url + number, leaderToken)))).containsExactly(matchesNumber);
        assertThat(ids(data(getAs(url + number.substring(0, number.length() - 1), leaderToken))))
                .containsExactly(matchesNumber);
        assertThat(ids(data(getAs(url + "노트북", leaderToken)))).containsExactly(matchesTitle, matchesNumber);
        assertThat(ids(data(getAs(url + "2099-9999", leaderToken)))).containsExactly(matchesTitle);
    }

    @Test
    void documentNumberWithItsFirstCharacterMissingNoLongerMatches() throws Exception {
        long document = approved();
        String number = jdbc.queryForObject(
                "SELECT doc_no FROM approval_documents WHERE id=?", String.class, document);
        String url = "/api/v1/approval-inbox?box=done&q=";
        assertThat(ids(data(getAs(url + number, leaderToken)))).containsExactly(document);
        assertThat(ids(data(getAs(url + number.substring(1), leaderToken)))).isEmpty();
    }

    private static List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.path("content").forEach(item -> ids.add(item.path("id").asLong()));
        return ids;
    }

    private long approved() throws Exception {
        long id = draft("GENERAL", Map.of("content", "test"));
        submit(id);
        data(postAs("/api/v1/approval-documents/" + id + "/approve", leaderToken, null));
        return id;
    }
    private static long inboxQueries(JdbcProbe.Trace trace) {
        return trace.queries.stream().filter(query -> query.sql.contains("from approval_documents d join approval_forms")
                || query.sql.startsWith("select document_id,approver_name,approver_title,status from approval_lines"))
                .count();
    }
}
