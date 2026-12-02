package com.minierp.backend.assistanteval;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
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

    /** 숫자 하나와 그 앞뒤 글자. 단위 확인(QTY)과 근거 확인(extract)이 같은 토큰 규칙을 쓰도록 한곳에서 만든다. */
    public record Token(String value, String before, String after) {
    }

    private static String clean(String text) {
        return THOUSANDS.matcher(LIST_MARKER.matcher(text).replaceAll("")).replaceAll("");
    }

    public static List<Token> tokens(String text) {
        String cleaned = clean(text);
        List<Token> result = new ArrayList<>();
        Matcher matcher = NUMBER.matcher(cleaned);
        while (matcher.find()) {
            result.add(new Token(normalize(matcher.group()),
                    cleaned.substring(Math.max(0, matcher.start() - 3), matcher.start()),
                    cleaned.substring(matcher.end(), Math.min(cleaned.length(), matcher.end() + 4))));
        }
        return result;
    }

    public static Set<String> extract(String text) {
        Set<String> result = new LinkedHashSet<>();
        tokens(text).forEach(token -> result.add(token.value()));
        return result;
    }
}
