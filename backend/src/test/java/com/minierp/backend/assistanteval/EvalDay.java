package com.minierp.backend.assistanteval;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 평가용 고정 날짜: 2026-09-23(수) 10:30 KST.
 * "오늘·이번 주·다음 주·이번 달"은 모두 이 날짜에서 계산한다. 주는 월요일~일요일.
 */
public final class EvalDay {
    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    public static final Instant NOW = Instant.parse("2026-09-23T01:30:00Z");
    public static final LocalDate TODAY = LocalDate.of(2026, 9, 23);
    /** 질문한 사람 4가지와 고정 데이터에서의 이름(fixture.sql). */
    public static final Map<String, String> PERSONA_NAMES = Map.of(
            "EMPLOYEE", "김하늘", "LEADER", "박서준", "HR", "이수진", "CHIEF", "한대표");

    private EvalDay() {
    }

    /** SQL과 questions.jsonl의 "@이름"이 가리키는 날짜들. */
    public static Map<String, Object> context() {
        LocalDate weekStart = TODAY.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate nextMonth = TODAY.plusMonths(1);
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("today", TODAY);
        values.put("tomorrow", TODAY.plusDays(1));
        values.put("year", TODAY.getYear());
        values.put("weekStart", weekStart);
        values.put("weekEnd", weekStart.plusDays(6));
        values.put("nextWeekStart", weekStart.plusDays(7));
        values.put("nextWeekEnd", weekStart.plusDays(13));
        values.put("monthStart", TODAY.withDayOfMonth(1));
        values.put("monthEnd", TODAY.with(TemporalAdjusters.lastDayOfMonth()));
        values.put("nextMonthStart", nextMonth.withDayOfMonth(1));
        values.put("nextMonthEnd", nextMonth.with(TemporalAdjusters.lastDayOfMonth()));
        return values;
    }
}
