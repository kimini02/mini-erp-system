package com.minierp.backend.experiment;

import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;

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
                    .append("\n- 문서번호 검색어 ").append(period.documentNumberQuery())
                    .append("\n- 상태 분포 ").append(period.dataset().states()).append("\n\n");
            appendReads(result, period);
            appendStability(result, period);
            appendWrites(result, period.writes());
            result.append("\n실행 계획 원본은 ").append(years).append("y/ 아래, ")
                    .append("SQL별 지표·응답 비교값·인덱스 통계는 results.json에 있습니다.\n");
        }
        return result.toString();
    }

    private static void appendReads(StringBuilder result, ApprovalInboxExperiment.Period period) {
        result.append("| 역할 | 경우 | 전체 | 반환 | 중앙값 ms | 최대 ms | 호출 Handler 읽기 |\n")
                .append("| --- | --- | ---: | ---: | ---: | ---: | ---: |\n");
        for (var row : period.reads()) {
            var latency = row.repositoryLatency();
            result.append(String.format(Locale.ROOT, "| %s | %s | %s | %d | %.3f | %.3f | %d |%n",
                    row.actor(), row.scenario(), row.total() == null ? "—" : row.total(), row.pageRows(),
                    latency.medianMs(), latency.maxMs(), row.handlerReads()));
        }
    }

    private static void appendStability(StringBuilder result, ApprovalInboxExperiment.Period period) {
        result.append("\n| 경우 | 계획 서명 | SQL 순서별 첫 노드 | 반복 | 읽기 최소 / 중앙 / 최대 |\n")
                .append("| --- | --- | --- | ---: | ---: |\n");
        for (var scenario : period.stability().get(0).calls().keySet()) {
            var calls = period.stability().stream().map(sample -> sample.calls().get(scenario)).toList();
            var groups = calls.stream().collect(Collectors.groupingBy(InboxReadMeasurements.StabilityCall::signature,
                    TreeMap::new, Collectors.toList()));
            groups.forEach((signature, group) -> {
                var firstTables = group.get(0).sql().stream()
                        .map(sql -> sql.plan().firstTable() == null ? "—" : sql.plan().firstTable()).toList();
                result.append("| ").append(scenario).append(" | ").append(signature, 0, 12)
                        .append(" | ").append(String.join(" → ", firstTables))
                        .append(" | ").append(group.size()).append(" | ")
                        .append(range(group, InboxReadMeasurements.StabilityCall::handlerReads)).append(" |\n");
            });
            result.append("| ").append(scenario).append(" | 전체 | — | ").append(calls.size())
                    .append(" | ").append(range(calls, InboxReadMeasurements.StabilityCall::handlerReads))
                    .append(" |\n");
        }
    }

    private static void appendWrites(StringBuilder result, InboxWriteMeasurements.Result writes) {
        result.append("\n| 쓰기 | 중앙값 ms | 최대 ms | INSERT JDBC 행 | UPDATE JDBC 행"
                        + " | Handler_write | Handler_update | 버퍼 풀 쓰기 요청 | LSN 증가 |\n")
                .append("| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |\n");
        writeLatency(result, "상신", writes.submit());
        writeLatency(result, "첫 승인", writes.approveFirst());
        writeLatency(result, "최종 승인", writes.approveFinal());
        result.append("\n쓰기 카운터는 별도로 실행한 단계별 최소 / 중앙 / 최대입니다. ")
                .append("Innodb_rows_* 미지원은 JSON에서 null로 표시합니다.\n\n");
        result.append("| 쓰기 전 테이블 | DATA_LENGTH B | INDEX_LENGTH B |\n")
                .append("| --- | ---: | ---: |\n");
        writes.sizesBeforeWrites().forEach(size -> result.append(String.format(Locale.ROOT, "| %s | %d | %d |%n",
                size.table(), size.dataLength(), size.indexLength())));
    }

    private static void writeLatency(StringBuilder result, String label, InboxWriteMeasurements.Stage stage) {
        var latency = stage.latency();
        var counters = stage.counterSamples();
        result.append(String.format(Locale.ROOT, "| %s | %.3f | %.3f | %s | %s | %s | %s | %s | %s |%n",
                label, latency.medianMs(), latency.maxMs(),
                range(counters, InboxWriteMeasurements.Counters::jdbcInsertReportedRows),
                range(counters, InboxWriteMeasurements.Counters::jdbcUpdateReportedRows),
                range(counters, InboxWriteMeasurements.Counters::handlerWrite),
                range(counters, InboxWriteMeasurements.Counters::handlerUpdate),
                range(counters, InboxWriteMeasurements.Counters::bufferPoolWriteRequests),
                range(counters, InboxWriteMeasurements.Counters::lsnCurrent)));
    }

    private static <T> String range(List<T> values, ToLongFunction<T> extract) {
        long[] sorted = values.stream().mapToLong(extract).sorted().toArray();
        int size = sorted.length;
        double median = size % 2 == 0 ? sorted[size / 2 - 1] / 2.0 + sorted[size / 2] / 2.0 : sorted[size / 2];
        return String.format(Locale.ROOT, "%d / %.1f / %d", sorted[0], median, sorted[size - 1]);
    }
}
