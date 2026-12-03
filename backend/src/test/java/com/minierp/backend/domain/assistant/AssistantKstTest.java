package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.minierp.backend.assistanteval.EvalDay;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;

/**
 * 서버 JVM은 UTC지만 "오늘·이번 주(월~일)·이번 달"은 업무 시간대(Asia/Seoul) 시계로 계산한다.
 * 한국 시간 00:00~09:00(UTC로는 전날)에 "오늘"이 어제가 되지 않는지 확인한다.
 * 이 클래스는 기본 시간대와 -Duser.timezone=UTC 두 가지로 돌려 본다.
 */
class AssistantKstTest extends AssistantTestSupport {
    private void at(String isoWithOffset) {
        Instant now = java.time.OffsetDateTime.parse(isoWithOffset).toInstant();
        when(clock.instant()).thenReturn(now);
        when(clock.millis()).thenReturn(now.toEpochMilli());
        when(clock.getZone()).thenReturn(ZoneId.of("Asia/Seoul"));
    }

    private String firstUserTurn() {
        return Msgs.messages(model.requests.get(0)).get(0).path("content").asText();
    }

    @Test
    void todayIsTheKoreanDateJustAfterMidnight() throws Exception {
        // 2026-09-23 00:30 KST = 2026-09-22 15:30 UTC. UTC 날짜로 계산하면 "오늘"이 9/22(화)가 된다.
        at("2026-09-23T00:30:00+09:00");
        System.out.println("[KST 시험] JVM 기본 시간대=" + TimeZone.getDefault().getID());
        model.then(Msgs.answer("CLARIFY", "NONE", "무엇을요?"));
        long user = userId("김하늘");
        Reply reply = chat(user, "오늘 몇 일이야?");
        assertThat(reply.status()).isEqualTo(200);
        assertThat(firstUserTurn()).contains("오늘: 2026-09-23(수)").contains("이번 주: 2026-09-21 ~ 2026-09-27 (월~일)")
                .doesNotContain("2026-09-22(화)");
        // 하루 한도 키와 기록 시각도 한국 날짜다.
        assertThat(redis.opsForValue().get("assistant:daily:" + user + ":2026-09-23")).isEqualTo("1");
        assertThat(redis.keys("assistant:daily:" + user + ":2026-09-22")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT DATE(created_at) FROM assistant_requests", Map.of(), String.class)).isEqualTo("2026-09-23");
    }

    @Test
    void sundayLateNightStaysInThisWeekAndMondayEarlyMorningStartsTheNext() throws Exception {
        at("2026-09-27T23:50:00+09:00");
        model.then(Msgs.answer("CLARIFY", "NONE", "무엇을요?"));
        chat(userId("김하늘"), "이번 주 휴가자?");
        assertThat(firstUserTurn()).contains("오늘: 2026-09-27(일)").contains("이번 주: 2026-09-21 ~ 2026-09-27 (월~일)");
        model.reset();
        at("2026-09-28T00:05:00+09:00");
        model.then(Msgs.answer("CLARIFY", "NONE", "무엇을요?"));
        chat(userId("박서준"), "이번 주 휴가자?");
        assertThat(firstUserTurn()).contains("오늘: 2026-09-28(월)").contains("이번 주: 2026-09-28 ~ 2026-10-04 (월~일)");
    }

    @Test
    void thisMonthIsTheKoreanMonthAtTheMonthBoundary() throws Exception {
        // 2026-10-01 00:10 KST = 2026-09-30 15:10 UTC. "이번 달"은 10월이다.
        at("2026-10-01T00:10:00+09:00");
        model.then(Msgs.tools(Msgs.toolUse("toolu_1", "get_my_attendance", "{}")))
                .then(Msgs.answer("ANSWER", "NONE", "이번 달 요약이에요.", "/attendance"));
        chat(userId("김하늘"), "이번 달 지각 몇 번이야?");
        JsonNode result = Msgs.messages(model.requests.get(1)).get(2).path("content").get(0);
        JsonNode data = JSON.readTree(result.path("content").asText()).path("data");
        assertThat(data.path("month").path("month").asText()).isEqualTo("2026-10");
        assertThat(data.path("today").path("date").asText()).isEqualTo("2026-10-01");
        assertThat(firstUserTurn()).contains("오늘: 2026-10-01(목)");
    }

    @Test
    void theAppClockIsKoreanEvenWhenTheJvmIsUtc() {
        // 운영 Clock 빈은 Asia/Seoul이다. 이 시계로 계산한 오늘은 JVM 기본 시간대와 무관하다.
        var appClock = new com.minierp.backend.global.config.ClockConfig().clock();
        assertThat(appClock.getZone()).isEqualTo(ZoneId.of("Asia/Seoul"));
        var at = java.time.Clock.fixed(Instant.parse("2026-09-22T15:30:00Z"), appClock.getZone());
        assertThat(java.time.LocalDate.now(at)).hasToString("2026-09-23");
        assertThat(List.of("UTC", "Asia/Seoul")).contains(TimeZone.getDefault().getID().equals("GMT") ? "UTC" : TimeZone.getDefault().getID());
    }
}
