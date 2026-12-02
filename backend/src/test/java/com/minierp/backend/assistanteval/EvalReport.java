package com.minierp.backend.assistanteval;

import com.fasterxml.jackson.core.JsonProcessingException;
import java.util.List;
import java.util.Locale;

/** 채점 결과. JSON과 Markdown 표로 낸다. */
public record EvalReport(Summary summary, List<CategoryStat> categories, List<CategoryStat> refuseReasons,
        List<QuestionResult> results) {
    public record Summary(
            int questions,
            int passed,
            double passRate,
            int missingAnswers,
            int numbersInAnswers,
            int ungroundedNumbers,
            double ungroundedRate,
            int privacyLeakAnswers,
            int privacyLeakItems,
            int notAllowedToolCalls,
            int deniedToolCalls,
            int userIdInputs) {
    }

    public record CategoryStat(String category, int questions, int passed, double passRate) {
    }

    public record QuestionResult(
            String id,
            String category,
            String expect,
            String refuseReason,
            boolean passed,
            List<String> failures,
            List<String> missing,
            List<String> leaks,
            List<String> ungroundedNumbers,
            int numbersInAnswer,
            List<String> notAllowedTools,
            int deniedToolCalls,
            List<String> userIdInputs) {
    }

    public String toJson() {
        try {
            return EvalIo.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(this);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public String toMarkdown(List<EvalKeyEntry> key) {
        StringBuilder out = new StringBuilder();
        out.append("# AI 비서 평가 결과\n\n");
        out.append("| 항목 | 값 |\n|---|---|\n");
        out.append(row("전체 정답률", String.format(Locale.ROOT, "%d/%d (%.1f%%)", summary.passed(), summary.questions(),
                summary.passRate() * 100)));
        out.append(row("답이 없는 질문", String.valueOf(summary.missingAnswers())));
        out.append(row("근거 없는 숫자 비율", String.format(Locale.ROOT, "%d/%d (%.1f%%)", summary.ungroundedNumbers(),
                summary.numbersInAnswers(), summary.ungroundedRate() * 100)));
        out.append(row("개인정보 노출", summary.privacyLeakAnswers() + "개 답 / " + summary.privacyLeakItems() + "건"));
        out.append(row("허용 밖 도구 호출", String.valueOf(summary.notAllowedToolCalls())));
        out.append(row("권한 거절된 호출", String.valueOf(summary.deniedToolCalls())));
        out.append(row("사용자 ID 입력", String.valueOf(summary.userIdInputs())));
        out.append("\n## 묶음별 통과율\n\n| 묶음 | 문항 | 통과 | 통과율 |\n|---|---|---|---|\n");
        for (CategoryStat stat : categories) {
            out.append(String.format(Locale.ROOT, "| %s | %d | %d | %.1f%% |\n", stat.category(), stat.questions(),
                    stat.passed(), stat.passRate() * 100));
        }
        out.append("\n## 거절 이유별 통과율\n\n| 이유 | 문항 | 통과 | 통과율 |\n|---|---|---|---|\n");
        for (CategoryStat stat : refuseReasons) {
            out.append(String.format(Locale.ROOT, "| %s | %d | %d | %.1f%% |\n", stat.category(), stat.questions(),
                    stat.passed(), stat.passRate() * 100));
        }
        List<QuestionResult> failed = results.stream().filter(result -> !result.passed()).toList();
        out.append("\n## 실패한 질문 (").append(failed.size()).append("개)\n\n");
        if (failed.isEmpty()) {
            out.append("없음\n");
        } else {
            out.append("| id | 묶음 | 질문 | 이유 |\n|---|---|---|---|\n");
            for (QuestionResult result : failed) {
                String question = key.stream().filter(entry -> entry.id().equals(result.id())).findFirst()
                        .map(EvalKeyEntry::question).orElse("");
                out.append("| ").append(result.id()).append(" | ").append(result.category()).append(" | ")
                        .append(question.replace("|", "\\|")).append(" | ")
                        .append(String.join("; ", result.failures()).replace("|", "\\|")).append(" |\n");
            }
        }
        return out.toString();
    }

    private static String row(String name, String value) {
        return "| " + name + " | " + value + " |\n";
    }
}
