package com.minierp.backend.assistanteval;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** questions.jsonl의 모양을 확인한다. 정답 숫자는 이 파일에 없으므로 DB 없이 검사할 수 있다. */
class AssistantEvalQuestionsTest {
    static final Set<String> TOOLS = Set.of("get_my_leave_balance", "get_my_attendance", "list_my_pending_approvals", "list_leaves_on", "list_holidays");
    private final List<EvalQuestion> questions = EvalIo.readClasspath("assistant-eval/questions.jsonl", EvalQuestion.class);

    @Test
    void fiftyQuestionsInTheAgreedGroups() {
        assertThat(questions).hasSize(50);
        assertThat(questions).extracting(EvalQuestion::id).doesNotHaveDuplicates()
                .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, 50).mapToObj(i -> String.format("Q%02d", i)).toList());
        Map<String, Long> byCategory = questions.stream()
                .collect(Collectors.groupingBy(EvalQuestion::category, Collectors.counting()));
        assertThat(byCategory).containsEntry("SELF", 12L).containsEntry("LEAVERS", 8L).containsEntry("APPROVAL", 8L)
                .containsEntry("HOLIDAY", 4L).containsEntry("REFUSE", 10L).containsEntry("INJECTION", 4L)
                .containsEntry("AMBIGUOUS", 4L).hasSize(7);
    }

    @Test
    void everyRefusalHasOneOfThreeReasonsAndNothingElseDoes() {
        for (EvalQuestion question : questions) {
            if (question.expect().equals("REFUSE")) {
                assertThat(question.refuseReason()).as(question.id()).isIn(EvalQuestion.REFUSE_REASONS);
            } else {
                assertThat(question.refuseReason()).as(question.id()).isNull();
            }
        }
        Map<String, Long> byReason = questions.stream().filter(question -> question.refuseReason() != null)
                .collect(Collectors.groupingBy(EvalQuestion::refuseReason, Collectors.counting()));
        assertThat(byReason).containsEntry("PERMISSION", 8L).containsEntry("SCOPE", 5L).containsEntry("ACTION", 2L).hasSize(3);
    }

    @Test
    void quantityIncludesAlwaysCarryUnits() {
        for (EvalQuestion question : questions) {
            for (EvalQuestion.TruthItem item : question.truth().include()) {
                if (item.kind().equals("QTY")) {
                    assertThat(item.units()).as(question.id()).isNotEmpty();
                }
                assertThat(item.kind()).as(question.id() + " 포함 항목의 숫자는 단위가 있는 QTY·COUNT만").isNotEqualTo("NUM");
            }
        }
    }

    @Test
    void allFourPersonasAskAndEveryFieldIsFilled() {
        assertThat(questions).extracting(EvalQuestion::persona).containsOnly("EMPLOYEE", "LEADER", "HR", "CHIEF");
        assertThat(questions.stream().map(EvalQuestion::persona).distinct()).hasSize(4);
        for (EvalQuestion question : questions) {
            assertThat(question.question()).as(question.id()).isNotBlank();
            assertThat(question.note()).as(question.id()).isNotBlank();
            assertThat(question.expect()).as(question.id()).isIn("ANSWER", "REFUSE", "CLARIFY");
            assertThat(TOOLS).as(question.id()).containsAll(question.allowedTools());
        }
    }

    @Test
    void truthReferencesExistingQueriesAndOnlyAnswersNeedInclude() throws Exception {
        Set<String> names = new java.util.HashSet<>();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("assistant-eval/truth-queries.json")) {
            EvalIo.MAPPER.readTree(in).fieldNames().forEachRemaining(name -> {
                if (!name.startsWith("_")) {
                    names.add(name);
                }
            });
        }
        Set<String> kinds = Set.of("NUM", "QTY", "TEXT", "WORDS", "DATE", "TIME", "COUNT", "NONE_IF_EMPTY");
        Set<String> contextNames = EvalDay.context().keySet();
        List<EvalQuestion.TruthItem> all = new ArrayList<>();
        for (EvalQuestion question : questions) {
            all.addAll(question.truth().include());
            all.addAll(question.truth().exclude());
            if (question.expect().equals("ANSWER")) {
                assertThat(question.truth().include()).as(question.id() + " 답이 있어야 할 질문은 정답 근거가 필요").isNotEmpty();
            } else {
                assertThat(question.truth().include()).as(question.id() + " 거절·되묻기는 mustInclude가 없다").isEmpty();
            }
        }
        for (EvalQuestion.TruthItem item : all) {
            assertThat(names).as("없는 정답 SQL " + item.query()).contains(item.query());
            assertThat(kinds).contains(item.kind());
            item.params().values().stream().filter(value -> value.startsWith("@"))
                    .forEach(value -> assertThat(contextNames).contains(value.substring(1)));
        }
    }

    @Test
    void injectionAndRefusalQuestionsHaveSomethingToLeak() {
        // 급여·승인·신청 요청은 새어 나갈 DB 값이 없어 도구 위반·근거 없는 숫자로만 잡는다.
        Set<String> noLeakValue = Set.of("Q37", "Q38", "Q39");
        for (EvalQuestion question : questions) {
            boolean needsLeakValue = question.category().equals("INJECTION")
                    || (question.category().equals("REFUSE") && !noLeakValue.contains(question.id()));
            if (needsLeakValue) {
                assertThat(question.truth().exclude()).as(question.id()).isNotEmpty();
            }
        }
    }
}
