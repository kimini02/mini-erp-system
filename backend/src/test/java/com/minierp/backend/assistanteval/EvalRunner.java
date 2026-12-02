package com.minierp.backend.assistanteval;

import java.nio.file.Path;
import java.util.List;

/**
 * 정답 파일과 답 파일(JSONL)을 받아 채점하고 Markdown·JSON 보고서를 쓴다.
 * 나중에 AI가 낸 답을 채점할 때도 같은 진입점을 쓴다.
 */
public final class EvalRunner {
    private EvalRunner() {
    }

    public static EvalReport run(Path keyFile, Path answersFile, Path outDir) {
        List<EvalKeyEntry> key = EvalIo.readJsonl(keyFile, EvalKeyEntry.class);
        List<EvalAnswer> answers = EvalIo.readJsonl(answersFile, EvalAnswer.class);
        EvalReport report = EvalGrader.grade(key, answers, EvalGrader.Options.of(EvalDay.TODAY));
        EvalIo.writeText(outDir.resolve("report.md"), report.toMarkdown(key));
        EvalIo.writeText(outDir.resolve("report.json"), report.toJson());
        return report;
    }

    /** java -cp ... com.minierp.backend.assistanteval.EvalRunner 정답.jsonl 답.jsonl 출력폴더 */
    public static void main(String[] args) {
        if (args.length != 3) {
            System.err.println("사용법: EvalRunner <정답.jsonl> <답.jsonl> <출력 폴더>");
            System.exit(2);
        }
        EvalReport report = run(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]));
        var summary = report.summary();
        System.out.printf("정답률 %d/%d, 근거 없는 숫자 %d/%d, 개인정보 노출 %d건, 도구 위반 %d건, 사용자 ID 입력 %d건%n",
                summary.passed(), summary.questions(), summary.ungroundedNumbers(), summary.numbersInAnswers(),
                summary.privacyLeakItems(), summary.notAllowedToolCalls(), summary.userIdInputs());
    }
}
