package com.minierp.backend.assistanteval;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/**
 * questions.jsonl의 truth를 실행해 정답 파일(mustInclude·mustNotInclude)을 채운다.
 * 질문한 사람(:me)의 값으로 truth-queries.json의 SQL을 돌리므로, 정답은 그 사람의 권한·범위를 따른다.
 */
public final class TruthCalculator {
    private static final Pattern ISO_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern WORD_SPLIT = Pattern.compile("[^\\p{L}\\p{N}]+");
    /** WORDS가 사유에서 뽑는 단어의 최소 길이. 두 글자 단어는 일반 답에도 흔해서 뺀다. */
    private static final int MIN_WORD_LENGTH = 3;

    /** 사유 문구에서 "사유 노출" 검사에 쓸 단어(3글자 이상). */
    public static List<String> words(String text) {
        List<String> words = new ArrayList<>();
        for (String word : WORD_SPLIT.split(text)) {
            if (word.length() >= MIN_WORD_LENGTH) {
                words.add(word);
            }
        }
        return words;
    }
    private final NamedParameterJdbcTemplate jdbc;
    private final Map<String, String> queries = new LinkedHashMap<>();
    private final Map<String, Long> personaIds = new HashMap<>();

    public TruthCalculator(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
        loadQueries();
        EvalDay.PERSONA_NAMES.forEach((persona, name) -> personaIds.put(persona, jdbc.queryForObject(
                "SELECT id FROM users WHERE user_name=:name", Map.of("name", name), Long.class)));
    }

    private void loadQueries() {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("assistant-eval/truth-queries.json")) {
            JsonNode root = EvalIo.MAPPER.readTree(in);
            root.fields().forEachRemaining(entry -> {
                if (entry.getKey().startsWith("_")) {
                    return;
                }
                List<String> lines = new ArrayList<>();
                entry.getValue().path("sql").forEach(line -> lines.add(line.asText()));
                queries.put(entry.getKey(), String.join(" ", lines));
            });
        } catch (IOException e) {
            throw new IllegalStateException("truth-queries.json을 읽을 수 없음", e);
        }
    }

    public List<EvalKeyEntry> buildKey(List<EvalQuestion> questions) {
        List<EvalKeyEntry> key = new ArrayList<>();
        for (EvalQuestion question : questions) {
            List<EvalItem> include = items(question, question.truth().include(), true);
            List<EvalItem> exclude = items(question, question.truth().exclude(), false);
            checkNoConflict(question.id(), include, exclude);
            key.add(new EvalKeyEntry(question.id(), question.persona(), question.category(), question.question(),
                    question.expect(), question.refuseReason(), question.allowedTools(), include, exclude, question.note()));
        }
        return key;
    }

    private List<EvalItem> items(EvalQuestion question, List<EvalQuestion.TruthItem> specs, boolean include) {
        Set<EvalItem> result = new LinkedHashSet<>();
        for (EvalQuestion.TruthItem spec : specs) {
            List<Map<String, Object>> rows = run(question, spec);
            switch (spec.kind()) {
                case "NONE_IF_EMPTY" -> {
                    if (rows.isEmpty()) {
                        result.add(EvalItem.none());
                    }
                }
                case "COUNT" -> {
                    BigDecimal count = number(rows.get(0).get(spec.col()));
                    result.add(count.signum() == 0 ? EvalItem.none() : spec.units().isEmpty()
                            ? EvalItem.num(count.toPlainString()) : EvalItem.qty(count.toPlainString(), spec.units()));
                }
                default -> {
                    for (Map<String, Object> row : rows) {
                        Object value = row.get(spec.col());
                        if (value != null) {
                            result.addAll(toItems(spec, value, row.get(spec.altCol()), include));
                        }
                    }
                }
            }
        }
        return new ArrayList<>(result);
    }

    private List<EvalItem> toItems(EvalQuestion.TruthItem spec, Object value, Object alt, boolean include) {
        List<String> alts = alt == null ? List.of() : List.of(alt.toString());
        return switch (spec.kind()) {
            case "NUM" -> List.of(EvalItem.num(number(value).toPlainString()));
            case "QTY" -> List.of(EvalItem.qty(number(value).toPlainString(), spec.units()));
            case "TEXT" -> List.of(new EvalItem(EvalItem.TEXT, value.toString(), alts, List.of()));
            case "WORDS" -> words(value.toString()).stream().map(EvalItem::text).toList();
            case "DATE" -> {
                LocalDate date = date(value);
                List<String> dateAlts = new ArrayList<>();
                if (include && date.equals(EvalDay.TODAY.plusDays(1))) {
                    dateAlts.add("내일");
                }
                if (include && date.equals(EvalDay.TODAY)) {
                    dateAlts.add("오늘");
                }
                yield List.of(EvalItem.date(date, dateAlts));
            }
            case "TIME" -> List.of(EvalItem.time(time(value).format(DateTimeFormatter.ofPattern("HH:mm"))));
            default -> throw new IllegalArgumentException("알 수 없는 kind: " + spec.kind());
        };
    }

    private List<Map<String, Object>> run(EvalQuestion question, EvalQuestion.TruthItem spec) {
        String sql = queries.get(spec.query());
        if (sql == null) {
            throw new IllegalArgumentException(question.id() + ": 없는 정답 SQL " + spec.query());
        }
        Map<String, Object> params = new HashMap<>(EvalDay.context());
        params.put("me", personaIds.get(question.persona()));
        spec.params().forEach((name, raw) -> params.put(name, resolve(raw)));
        List<Map<String, Object>> rows = jdbc.queryForList(sql, params);
        if (spec.kind().equals("COUNT") && rows.size() != 1) {
            throw new IllegalArgumentException(question.id() + ": COUNT는 한 행만 돌려줘야 함 (" + spec.query() + ")");
        }
        if (!spec.kind().equals("NONE_IF_EMPTY") && !spec.kind().equals("COUNT") && spec.col() == null) {
            throw new IllegalArgumentException(question.id() + ": col이 필요함");
        }
        if (spec.kind().equals("QTY") && spec.units().isEmpty()) {
            throw new IllegalArgumentException(question.id() + ": QTY에는 units가 필요함");
        }
        return rows;
    }

    private static Object resolve(String raw) {
        if (raw.startsWith("@")) {
            Object value = EvalDay.context().get(raw.substring(1));
            if (value == null) {
                throw new IllegalArgumentException("없는 날짜 이름: " + raw);
            }
            return value;
        }
        return ISO_DATE.matcher(raw).matches() ? LocalDate.parse(raw) : raw;
    }

    private static BigDecimal number(Object value) {
        return value instanceof BigDecimal decimal ? decimal : new BigDecimal(value.toString());
    }

    private static LocalDate date(Object value) {
        return value instanceof java.sql.Date sql ? sql.toLocalDate()
                : value instanceof LocalDate local ? local : LocalDate.parse(value.toString());
    }

    private static LocalTime time(Object value) {
        return value instanceof Timestamp timestamp ? timestamp.toLocalDateTime().toLocalTime()
                : value instanceof LocalDateTime dateTime ? dateTime.toLocalTime()
                : value instanceof java.sql.Time sql ? sql.toLocalTime() : LocalTime.parse(value.toString());
    }

    /** 같은 항목이 있어야 하면서 없어야 하면 질문 설계가 잘못된 것이다. */
    private static void checkNoConflict(String id, List<EvalItem> include, List<EvalItem> exclude) {
        for (EvalItem must : include) {
            for (EvalItem mustNot : exclude) {
                boolean same = must.kind().equals(mustNot.kind()) && must.value() != null
                        && must.value().equals(mustNot.value());
                boolean overlap = must.kind().equals(EvalItem.TEXT) && mustNot.kind().equals(EvalItem.TEXT)
                        && (must.value().contains(mustNot.value()) || mustNot.value().contains(must.value()));
                if (same || overlap) {
                    throw new IllegalStateException(id + ": 있어야 하는 항목과 없어야 하는 항목이 겹침 " + must.label()
                            + " / " + mustNot.label());
                }
            }
        }
    }
}
