package com.minierp.backend.assistanteval;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 글 속의 숫자를 같은 방식으로 뽑는다. 정답 채우기와 "근거 없는 숫자" 확인이 같은 규칙을 쓴다. */
public final class NumberTokens {
    private static final Pattern NUMBER = Pattern.compile("(?<![\\d.])\\d+(?:\\.\\d+)?");
    private static final Pattern THOUSANDS = Pattern.compile("(?<=\\d),(?=\\d{3}(?!\\d))");
    // 마크다운 목록 번호("1. ", "2) ")는 값이 아니라 순서 표시다.
    private static final Pattern LIST_MARKER = Pattern.compile("(?m)^\\s*\\d{1,2}[.)]\\s");

    private NumberTokens() {
    }

    /** 8.0 → "8", 08 → "8", 8.50 → "8.5". */
    public static String normalize(String number) {
        BigDecimal value = new BigDecimal(number.trim());
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }

    public static Set<String> extract(String text) {
        String cleaned = THOUSANDS.matcher(LIST_MARKER.matcher(text).replaceAll("")).replaceAll("");
        Set<String> result = new LinkedHashSet<>();
        Matcher matcher = NUMBER.matcher(cleaned);
        while (matcher.find()) {
            result.add(normalize(matcher.group()));
        }
        return result;
    }

    /** 같은 숫자가 여러 번 나와도 번호 하나로 세는 extract와 달리, 나온 횟수 그대로 센다. */
    public static int count(String text) {
        String cleaned = THOUSANDS.matcher(LIST_MARKER.matcher(text).replaceAll("")).replaceAll("");
        Matcher matcher = NUMBER.matcher(cleaned);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }
}
