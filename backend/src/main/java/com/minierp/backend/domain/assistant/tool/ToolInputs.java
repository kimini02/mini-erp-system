package com.minierp.backend.domain.assistant.tool;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;

/** 도구 입력 읽기와 결과 값 다듬기 도우미. */
final class ToolInputs {
    private ToolInputs() {
    }

    static LocalDate date(JsonNode input, String field) {
        JsonNode node = input.get(field);
        if (node == null || !node.isTextual()) {
            throw new ToolInputException(field + "은(는) YYYY-MM-DD 형식의 날짜여야 합니다.");
        }
        try {
            return LocalDate.parse(node.asText());
        } catch (DateTimeParseException e) {
            throw new ToolInputException(field + "은(는) YYYY-MM-DD 형식의 날짜여야 합니다.");
        }
    }

    /** from~to(양 끝 포함). 순서가 바뀌었거나 너무 길면 오류. */
    static LocalDate[] range(JsonNode input, int maxDays) {
        LocalDate from = date(input, "from");
        LocalDate to = date(input, "to");
        if (to.isBefore(from)) {
            throw new ToolInputException("to는 from보다 같거나 늦어야 합니다.");
        }
        if (from.plusDays(maxDays).isBefore(to)) {
            throw new ToolInputException("한 번에 조회할 수 있는 기간은 " + maxDays + "일까지입니다. 기간을 나누어 조회하세요.");
        }
        return new LocalDate[] { from, to };
    }

    /** 8.0 → 8, 8.5 → 8.5. 지수 표기를 피하려고 숫자 형태로 돌려준다. */
    static Number days(BigDecimal value) {
        if (value == null) {
            return 0;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() <= 0 ? (Number) stripped.longValueExact() : (Number) stripped.doubleValue();
    }

    static Map<String, Object> map(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            result.put((String) pairs[i], pairs[i + 1]);
        }
        return result;
    }
}
