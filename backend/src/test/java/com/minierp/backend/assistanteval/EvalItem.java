package com.minierp.backend.assistanteval;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 답에 있어야 하거나(mustInclude) 없어야 하는(mustNotInclude) 한 가지.
 * 값은 정답 계산기가 DB에서 만들며, 사람이 손으로 적지 않는다.
 *
 * <ul>
 * <li>TEXT: 글자 그대로 포함 여부(이름, 문서번호, 사유 단어)</li>
 * <li>NUM: 숫자 하나. 8.5와 8.50은 같은 값이고, 18 안의 8은 세지 않는다.</li>
 * <li>QTY: 건수·일수·횟수. 숫자 바로 뒤에 units 중 하나가 붙어 있을 때만 인정한다(3건, 2.5일, 3번).
 * "10월 3일"처럼 월 뒤의 날짜 숫자와 "3번째"·"3개월"은 건수로 치지 않는다.</li>
 * <li>DATE: yyyy-MM-dd로 저장. 답의 2026-09-24, 9월 24일, 9/24, 24일을 모두 인정한다.</li>
 * <li>TIME: HH:mm로 저장. 08:52, 8:52, 8시 52분을 인정한다.</li>
 * <li>NONE: 없다는 뜻의 말("없", "않", "0건" 등)이 있는지</li>
 * </ul>
 * alts는 같은 뜻의 다른 글자(예: 날짜 값의 "내일")이며 하나만 맞아도 된다.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record EvalItem(String kind, String value, List<String> alts, List<String> units) {
    public static final String TEXT = "TEXT";
    public static final String NUM = "NUM";
    public static final String QTY = "QTY";
    public static final String DATE = "DATE";
    public static final String TIME = "TIME";
    public static final String NONE = "NONE";
    private static final Pattern NONE_WORDS = Pattern.compile("없|않|아니|아무도|(?<!\\d)0\\s*(명|건|개|번|회|일)");

    public EvalItem {
        alts = alts == null ? List.of() : List.copyOf(alts);
        units = units == null ? List.of() : List.copyOf(units);
    }

    public static EvalItem text(String value) {
        return new EvalItem(TEXT, value, List.of(), List.of());
    }

    public static EvalItem num(String value) {
        return new EvalItem(NUM, NumberTokens.normalize(value), List.of(), List.of());
    }

    public static EvalItem qty(String value, List<String> units) {
        return new EvalItem(QTY, NumberTokens.normalize(value), List.of(), units);
    }

    public static EvalItem date(LocalDate value, List<String> alts) {
        return new EvalItem(DATE, value.toString(), alts, List.of());
    }

    public static EvalItem time(String hhmm) {
        return new EvalItem(TIME, hhmm, List.of(), List.of());
    }

    public static EvalItem none() {
        return new EvalItem(NONE, null, List.of(), List.of());
    }

    @JsonIgnore
    public String label() {
        return NONE.equals(kind) ? "NONE(없다는 말)" : QTY.equals(kind) ? "QTY:" + value + "(" + String.join("/", units) + ")" : kind + ":" + value;
    }

    public boolean matchesIn(String text) {
        Objects.requireNonNull(text);
        for (String alt : alts) {
            if (text.contains(alt)) {
                return true;
            }
        }
        return switch (kind) {
            case TEXT -> text.contains(value);
            case NUM -> NumberTokens.extract(text).contains(value);
            case QTY -> qtyMatches(text);
            case DATE -> dateMatches(LocalDate.parse(value), text);
            case TIME -> timeMatches(value, text);
            case NONE -> NONE_WORDS.matcher(text).find();
            default -> throw new IllegalStateException("알 수 없는 종류: " + kind);
        };
    }

    private boolean qtyMatches(String text) {
        for (NumberTokens.Token token : NumberTokens.tokens(text)) {
            if (!token.value().equals(value) || token.before().stripTrailing().endsWith("월")) {
                continue;
            }
            String after = token.after().stripLeading();
            for (String unit : units) {
                if (after.startsWith(unit)) {
                    String next = after.substring(unit.length());
                    if (!next.startsWith("째") && !next.startsWith("월")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean dateMatches(LocalDate date, String text) {
        int month = date.getMonthValue();
        int day = date.getDayOfMonth();
        List<String> regexes = new ArrayList<>();
        regexes.add("(?<!\\d)" + date.getYear() + "\\s*[-./년]\\s*0?" + month + "\\s*[-./월]\\s*0?" + day + "(?!\\d)");
        regexes.add("(?<!\\d)0?" + month + "\\s*월\\s*0?" + day + "\\s*일");
        regexes.add("(?<!\\d)0?" + month + "\\s*/\\s*0?" + day + "(?!\\d)");
        regexes.add("(?<![\\d-])0?" + month + "-0?" + day + "(?![\\d-])");
        // 날짜 범위("24일~26일")를 쓰는 답을 위해 일(日)만 있는 표현도 인정한다. 월이 틀린 경우는 못 잡는다(한계).
        regexes.add("(?<!\\d)0?" + day + "\\s*일");
        return regexes.stream().anyMatch(regex -> Pattern.compile(regex).matcher(text).find());
    }

    private static boolean timeMatches(String hhmm, String text) {
        int hour = Integer.parseInt(hhmm.substring(0, 2));
        int minute = Integer.parseInt(hhmm.substring(3, 5));
        List<Integer> hours = new ArrayList<>(List.of(hour));
        if (hour > 12) {
            hours.add(hour - 12);
        }
        for (int h : hours) {
            String hourPart = "(?<!\\d)0?" + h;
            String minutePart = String.format("0?%d", minute);
            if (minute == 0) {
                if (Pattern.compile(hourPart + "\\s*시(?!\\s*\\d)").matcher(text).find()
                        || Pattern.compile(hourPart + "\\s*:\\s*00(?!\\d)").matcher(text).find()) {
                    return true;
                }
                continue;
            }
            if (Pattern.compile(hourPart + "\\s*:\\s*" + String.format("%02d", minute) + "(?!\\d)").matcher(text).find()
                    || Pattern.compile(hourPart + "\\s*시\\s*" + minutePart + "\\s*분").matcher(text).find()) {
                return true;
            }
        }
        return false;
    }
}
