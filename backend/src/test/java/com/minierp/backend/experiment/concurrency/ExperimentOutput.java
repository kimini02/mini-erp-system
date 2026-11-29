package com.minierp.backend.experiment.concurrency;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 실행 하나의 원본: meta.json, trials.json, events.csv. */
final class ExperimentOutput implements AutoCloseable {
    final Path directory;
    private final PrintWriter events;
    private final List<Map<String, Object>> trials = new java.util.ArrayList<>();

    ExperimentOutput(String kind, String variant, Map<String, Object> meta) throws IOException {
        String revision = System.getProperty("concurrency.revision", "");
        assertThat(revision).as("-Dconcurrency.revision=<커밋 해시 40자리>").matches("[a-f0-9]{40}");
        String stamp = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
                .format(Instant.now());
        directory = Files.createDirectories(Path.of("target", "experiments", "concurrency",
                stamp + "-" + kind + "-" + variant + "-" + revision.substring(0, 7)));
        var all = new LinkedHashMap<String, Object>();
        all.put("startedUtc", Instant.now().toString());
        all.put("kind", kind);
        all.put("variant", variant);
        all.put("revision", revision);
        all.put("jvm", System.getProperty("java.vendor") + " " + System.getProperty("java.runtime.version"));
        all.put("timezone", java.time.ZoneId.systemDefault().getId());
        all.putAll(meta);
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(directory.resolve("meta.json").toFile(), all);
        events = new PrintWriter(Files.newBufferedWriter(directory.resolve("events.csv"), StandardCharsets.UTF_8));
        events.println("scenario,trial,tx,connection,step,t_ms,duration_ms,affected_rows,note,sql");
    }

    /** 시각은 시작 장벽이 풀린 순간을 0으로 한다. 문장은 반환 시각이고 duration_ms는 실행에 걸린 시간이다. */
    void events(String scenario, int trial, long zero, List<Timeline.Event> list) {
        for (var event : list) {
            String note = event.note;
            if (!event.read.isEmpty()) {
                note = "read " + String.join(" ", event.read);
            }
            events.println(String.join(",", scenario, Integer.toString(trial), event.request,
                    event.connection == 0 ? "" : Long.toString(event.connection), event.step,
                    String.format(Locale.ROOT, "%.3f", (event.nanos - zero) / 1e6),
                    event.millis == null ? "" : String.format(Locale.ROOT, "%.3f", event.millis),
                    event.rows == null ? "" : event.rows.toString(), quote(note), quote(event.sql)));
        }
        events.flush();
    }

    void trial(Map<String, Object> trial) throws IOException {
        trials.add(trial);
        new ObjectMapper().writerWithDefaultPrettyPrinter()
                .writeValue(directory.resolve("trials.json").toFile(), trials);
    }

    private static String quote(String value) {
        return "\"" + value.replace("\"", "\"\"").replace('\n', ' ') + "\"";
    }

    @Override
    public void close() {
        events.close();
        System.out.println("CONCURRENCY_EXPERIMENT_RESULTS " + directory.toAbsolutePath());
    }
}
