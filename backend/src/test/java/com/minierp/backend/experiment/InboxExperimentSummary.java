package com.minierp.backend.experiment;

import java.util.Locale;

final class InboxExperimentSummary {
    private InboxExperimentSummary() {
    }

    static String render(ApprovalInboxExperiment.Run run) {
        var result = new StringBuilder("# 결재함 조회 실험 결과\n\n");
        result.append("- 커밋 ").append(run.commit()).append("\n- 시작(UTC) ").append(run.startedUtc())
                .append("\n- 환경 ").append(run.host()).append("\n- 설정 ").append(run.settings()).append("\n");
        for (var period : run.periods()) {
            int years = period.years();
            result.append("\n## ").append(years).append("년\n\n");
            result.append("- MariaDB ").append(period.database())
                    .append("\n- 사원 ").append(period.dataset().employees())
                    .append("명, 문서 ").append(period.dataset().documents())
                    .append("건, 결재·참조 줄 ").append(period.dataset().lines()).append("개")
                    .append("\n- 상태 분포 ").append(period.dataset().states()).append("\n\n");
            result.append("배지 행의 전체 값은 완료함 건수입니다. 시간 단위는 ms입니다.\n\n");
            result.append("| 역할 | 경우 | 범위 | 전체 | 반환 | 중앙값 | p95 | 최대 | Handler | 첫 테이블 | filesort |\n")
                    .append("| --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |\n");
            for (var row : period.reads()) {
                var latency = row.repositoryLatency();
                result.append(String.format(Locale.ROOT,
                        "| %s | %s | 호출 전체 | %d | %d | %.3f | %.3f | %.3f | %d | — | — |%n",
                        row.actor(), row.scenario(), row.total(), row.pageRows(),
                        latency.medianMs(), latency.p95Ms(), latency.maxMs(),
                        row.sql().stream().mapToLong(InboxReadMeasurements.SqlResult::handlerReads).sum()));
                for (var sql : row.sql()) {
                    var plan = sql.plan();
                    result.append(String.format(Locale.ROOT,
                            "| %s | %s | %s | — | — | %.3f | %.3f | %.3f | %d | %s | %s |%n",
                            row.actor(), row.scenario(), sql.statement(), sql.latency().medianMs(),
                            sql.latency().p95Ms(), sql.latency().maxMs(), sql.handlerReads(),
                            plan.firstTable() == null ? "—" : plan.firstTable(), plan.filesort() ? "예" : "아니요"));
                }
            }
            result.append("\n실행 계획 원본은 ").append(years).append("y/ 아래, 인덱스 통계는 results.json에 있습니다.\n\n");
            result.append("| 완료함 | 다른 조인 서명 | 첫 테이블별 횟수 |\n| --- | ---: | --- |\n");
            var firstIteration = period.stability().get(0);
            for (String key : firstIteration.plans().keySet()) {
                var signatures = period.stability().stream().map(sample -> sample.plans().get(key)).toList();
                var firstTables = new java.util.TreeMap<String, Long>();
                signatures.forEach(plan -> firstTables.merge(
                        plan.firstTable() == null ? "없음" : plan.firstTable(), 1L, Long::sum));
                result.append("| ").append(key).append(" | ")
                        .append(signatures.stream().map(InboxReadMeasurements.Plan::signature).distinct().count())
                        .append(" | ").append(firstTables).append(" |\n");
            }
            result.append("\n| 쓰기 | N | 중앙값 | p95 | 최대 |\n| --- | ---: | ---: | ---: | ---: |\n");
            writeLatency(result, "상신", period.writes().submit());
            writeLatency(result, "첫 승인", period.writes().approveFirst());
            writeLatency(result, "최종 승인", period.writes().approveFinal());
        }
        return result.toString();
    }

    private static void writeLatency(StringBuilder result, String label, InboxReadMeasurements.Latency latency) {
        result.append(String.format(Locale.ROOT, "| %s | %d | %.3f | %.3f | %.3f |%n",
                label, latency.samples(), latency.medianMs(), latency.p95Ms(), latency.maxMs()));
    }
}
