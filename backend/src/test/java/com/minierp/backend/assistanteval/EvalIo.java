package com.minierp.backend.assistanteval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** JSONL(한 줄에 JSON 하나) 읽기·쓰기. */
public final class EvalIo {
    public static final ObjectMapper MAPPER = new ObjectMapper().disable(SerializationFeature.INDENT_OUTPUT);

    private EvalIo() {
    }

    public static <T> List<T> readJsonl(Path path, Class<T> type) {
        try (InputStream in = Files.newInputStream(path)) {
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), type, path.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(path.toString(), e);
        }
    }

    public static <T> List<T> readClasspath(String resource, Class<T> type) {
        try (InputStream in = EvalIo.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalArgumentException("클래스패스에 없음: " + resource);
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8), type, resource);
        } catch (IOException e) {
            throw new UncheckedIOException(resource, e);
        }
    }

    private static <T> List<T> parse(String text, Class<T> type, String source) {
        List<T> result = new ArrayList<>();
        int lineNumber = 0;
        for (String line : text.split("\\R")) {
            lineNumber++;
            if (line.isBlank()) {
                continue;
            }
            try {
                result.add(MAPPER.readValue(line, type));
            } catch (IOException e) {
                throw new IllegalArgumentException(source + ":" + lineNumber + " 줄을 읽을 수 없음: " + e.getMessage(), e);
            }
        }
        return result;
    }

    public static void writeJsonl(Path path, List<?> rows) {
        try {
            Files.createDirectories(path.toAbsolutePath().getParent());
            StringBuilder out = new StringBuilder();
            for (Object row : rows) {
                out.append(MAPPER.writeValueAsString(row)).append('\n');
            }
            Files.writeString(path, out.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(path.toString(), e);
        }
    }

    public static void writeText(Path path, String text) {
        try {
            Files.createDirectories(path.toAbsolutePath().getParent());
            Files.writeString(path, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(path.toString(), e);
        }
    }
}
