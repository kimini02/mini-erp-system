package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** "답이 틀렸어요": 본인 요청에만, 한 번만, 이유 코드와 시각만 남긴다(답 원문·자유 입력은 저장하지 않는다). */
class AssistantFeedbackTest extends AssistantTestSupport {
    @Test
    void theAskerCanMarkAnAnswerOnceAndOnlyTheReasonCodeIsStored() throws Exception {
        long asker = userId("김하늘");
        String requestId = ask(asker);
        Map<String, Object> before = row(requestId);
        assertThat(before.get("feedback_reason")).isNull();

        // 정해 두지 않은 칸(자유 입력)을 보내도 저장되지 않는다.
        Reply first = feedback(asker, Map.of("requestId", requestId, "reason", "WRONG_NUMBER", "comment", "비밀 메모 8.5일"));
        assertThat(first.status()).isEqualTo(200);
        Map<String, Object> after = row(requestId);
        assertThat(after.get("feedback_reason")).isEqualTo("WRONG_NUMBER");
        assertThat(after.get("feedback_at")).isNotNull();
        assertThat(after.toString()).doesNotContain("비밀 메모").doesNotContain("남은 연차는");
        // 표시 두 칸 말고는 아무것도 바뀌지 않고, 새 행도 생기지 않는다.
        var changed = new HashMap<>(after);
        changed.put("feedback_reason", null);
        changed.put("feedback_at", null);
        assertThat(changed).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assistant_requests", Map.of(), Integer.class)).isEqualTo(1);

        Reply second = feedback(asker, Map.of("requestId", requestId, "reason", "OTHER"));
        assertThat(second.status()).isEqualTo(409);
        assertThat(row(requestId).get("feedback_reason")).isEqualTo("WRONG_NUMBER");
    }

    @Test
    void anotherUsersRequestLooksExactlyLikeAMissingOne() throws Exception {
        String requestId = ask(userId("김하늘"));
        long other = userId("윤지호");
        Reply theirs = feedback(other, Map.of("requestId", requestId, "reason", "OTHER"));
        Reply missing = feedback(other, Map.of("requestId", "999999", "reason", "OTHER"));
        assertThat(theirs.status()).isEqualTo(404);
        assertThat(missing.status()).isEqualTo(404);
        assertThat(theirs.body().path("error")).isEqualTo(missing.body().path("error"));
        assertThat(row(requestId).get("feedback_reason")).isNull();
    }

    @Test
    void unknownReasonAndMalformedIdAreRejected() throws Exception {
        long asker = userId("김하늘");
        String requestId = ask(asker);
        for (Map<String, Object> body : List.<Map<String, Object>>of(Map.of("requestId", requestId, "reason", "BECAUSE"),
                Map.of("requestId", requestId), Map.of("requestId", "abc", "reason", "OTHER"),
                Map.of("requestId", "-1", "reason", "OTHER"), Map.of("reason", "OTHER"))) {
            assertThat(feedback(asker, body).status()).as(body.toString()).isEqualTo(400);
        }
        assertThat(row(requestId).get("feedback_reason")).isNull();
    }

    private String ask(long userId) throws Exception {
        model.then(Msgs.answer("ANSWER", "NONE", "남은 연차는 8.5일입니다."));
        return chat(userId, "내 연차 몇 개 남았어?").data().path("requestId").asText();
    }

    private Map<String, Object> row(String requestId) {
        return jdbc.queryForMap("SELECT * FROM assistant_requests WHERE id=:id", Map.of("id", requestId));
    }

    private Reply feedback(long userId, Map<String, Object> body) throws Exception {
        var response = mvc.perform(post("/api/v1/assistant/feedback").header("Authorization", "Bearer " + token(userId))
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body))).andReturn().getResponse();
        return new Reply(response.getStatus(), JSON.readTree(response.getContentAsString()));
    }
}
