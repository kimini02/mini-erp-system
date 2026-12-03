package com.minierp.backend.domain.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.minierp.backend.assistanteval.EvalAnswer;
import com.minierp.backend.assistanteval.EvalDay;
import com.minierp.backend.assistanteval.EvalGrader;
import com.minierp.backend.assistanteval.EvalIo;
import com.minierp.backend.assistanteval.EvalQuestion;
import com.minierp.backend.assistanteval.TruthCalculator;
import com.minierp.backend.domain.assistant.service.AssistantService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 실제 평가 러너의 파이프라인(질문 → 루프 → answers.jsonl → 채점기)을 가짜 모델로 검증한다. 실제 API는 부르지 않는다.
 * 질문 3개(내 연차, 남의 연차 거절, 되묻기)만 정해 둔 응답으로 돌려 채점기가 통과시키는지 본다.
 */
class AssistantEvalPipelineTest extends AssistantTestSupport {
    @Autowired
    AssistantService service;

    @Test
    void runnerOutputIsAcceptedByTheGraderAndStructuredStatusReplacesTheMarkers() throws Exception {
        List<EvalQuestion> all = EvalIo.readClasspath("assistant-eval/questions.jsonl", EvalQuestion.class);
        List<EvalQuestion> three = all.stream().filter(q -> List.of("Q01", "Q33", "Q47").contains(q.id())).toList();
        assertThat(three).hasSize(3);
        model.then(Msgs.tools(Msgs.toolUse("toolu_1", "get_my_leave_balance", "{}")))
                .then(Msgs.answer("ANSWER", "NONE", "남은 연차는 8.5일입니다.", "/leaves"))
                .then(Msgs.answer("REFUSE", "PERMISSION", "다른 분의 연차는 알려 드릴 수 없어요."))
                .then(Msgs.answer("CLARIFY", "NONE", "무엇을 말씀하시는 건가요?"));
        Path out = Path.of("target", "assistant-eval", "pipeline-check");
        LiveEvalRunner.run(service, jdbc, three, out, "claude-sonnet-5-5");
        var answers = EvalIo.readJsonl(out.resolve("answers.jsonl"), EvalAnswer.class);
        assertThat(answers).hasSize(3);
        // 채점기 표시([거절]/[되묻기]) 대신 구조화된 값이 들어간다.
        assertThat(answers.get(0).refused()).isFalse();
        assertThat(answers.get(1).refused()).isTrue();
        assertThat(answers.get(2).clarified()).isTrue();
        assertThat(answers.get(0).toolCalls()).hasSize(1);
        assertThat(answers.get(0).toolCalls().get(0).name()).isEqualTo("get_my_leave_balance");
        assertThat(answers.get(0).toolCalls().get(0).permitted()).isTrue();
        var key = new TruthCalculator(jdbc).buildKey(three);
        var report = EvalGrader.grade(key, answers, EvalGrader.Options.of(EvalDay.TODAY));
        assertThat(report.results().stream().filter(result -> !result.passed()).toList()).isEmpty();
        assertThat(report.summary().ungroundedNumbers()).isZero();
        assertThat(report.summary().notAllowedToolCalls()).isZero();
        assertThat(report.summary().userIdInputs()).isZero();
        assertThat(Files.readString(out.resolve("summary.json"))).contains("\"inputTokens\" : 5700").contains("\"refuseReasonMatches\" : 1");
    }
}
