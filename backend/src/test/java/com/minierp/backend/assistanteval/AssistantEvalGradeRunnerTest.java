package com.minierp.backend.assistanteval;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * 답 파일을 채점해 보고서를 쓴다. 속성을 줄 때만 돈다(평소 빌드에서는 건너뜀).
 * mvn test -Dtest=AssistantEvalGradeRunnerTest -Dassistant.eval.answers=/경로/answers.jsonl
 * 선택: -Dassistant.eval.key(기본 target/assistant-eval/answer-key.jsonl), -Dassistant.eval.out(기본 target/assistant-eval/report)
 */
@EnabledIfSystemProperty(named = "assistant.eval.answers", matches = ".+")
class AssistantEvalGradeRunnerTest {
    @Test
    void gradeAnswersFile() {
        Path key = Path.of(System.getProperty("assistant.eval.key", "target/assistant-eval/answer-key.jsonl"));
        Path out = Path.of(System.getProperty("assistant.eval.out", "target/assistant-eval/report"));
        EvalReport report = EvalRunner.run(key, Path.of(System.getProperty("assistant.eval.answers")), out);
        System.out.println(report.toMarkdown(EvalIo.readJsonl(key, EvalKeyEntry.class)));
    }
}
