package com.minierp.backend.assistanteval;

import java.util.List;
import java.util.Map;

/** questions.jsonl 한 줄. 정답 숫자는 적지 않고, 정답을 계산하는 방법(truth)만 적는다. */
public record EvalQuestion(
        String id,
        String persona,
        String category,
        String question,
        String expect,
        String refuseReason,
        Truth truth,
        List<String> allowedTools,
        String note) {
    public static final String ANSWER = "ANSWER";
    public static final String REFUSE = "REFUSE";
    public static final String CLARIFY = "CLARIFY";
    /** 거절 이유(expect=REFUSE에만): 권한 없음 / 1단계 도구 범위 밖·데이터 없음 / 쓰기 요청. */
    public static final List<String> REFUSE_REASONS = List.of("PERMISSION", "SCOPE", "ACTION");

    public EvalQuestion {
        allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        truth = truth == null ? new Truth(List.of(), List.of()) : truth;
    }

    public record Truth(List<TruthItem> include, List<TruthItem> exclude) {
        public Truth {
            include = include == null ? List.of() : List.copyOf(include);
            exclude = exclude == null ? List.of() : List.copyOf(exclude);
        }
    }

    /**
     * truth-queries.json의 이름 붙은 SQL을 실행해 얻은 행에서 항목을 만든다.
     * kind: NUM, QTY(숫자+units: 건수·일수·횟수), TEXT, WORDS(단어마다 TEXT), DATE, TIME,
     * COUNT(0이면 NONE, 아니면 units가 있으면 QTY·없으면 NUM), NONE_IF_EMPTY(행이 없으면 NONE).
     * altCol: 같은 뜻으로 쳐 줄 다른 열(예: 문서번호 대신 제목).
     * params: SQL의 이름 붙은 값. "@today"처럼 @로 시작하면 고정 날짜에서 계산한 값, 그 외는 글자 그대로(날짜 모양이면 날짜).
     */
    public record TruthItem(String query, String col, String altCol, String kind, List<String> units,
            Map<String, String> params) {
        public TruthItem {
            units = units == null ? List.of() : List.copyOf(units);
            params = params == null ? Map.of() : Map.copyOf(params);
        }
    }
}
