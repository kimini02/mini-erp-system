package com.minierp.backend.experiment.concurrency;

import org.testcontainers.containers.MariaDBContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** SHOW ENGINE INNODB STATUS에서 외래 키 오류와 잠금 대기를 읽는다. PROCESS 권한이 필요해 root로 접속한다. */
final class InnoDbMonitor {
    /**
     * MariaDB 10.11은 "FOREIGN KEY (...) REFERENCES ... in parent table, in index X tuple:"로 적지만 X는 외래 키가
     * 쓰는 자식 테이블 쪽 인덱스다(users에는 없는 approval_lines 인덱스 이름이 나온다). 다음 줄의
     * "But in parent table ..., in index PRIMARY"가 부모 쪽이다.
     */
    private static final Pattern CHILD_INDEX = Pattern.compile("REFERENCES .* table, in index `?([A-Za-z0-9_]+)`?");
    private static final Pattern WAITING_LOCK = Pattern.compile(
            "RECORD LOCKS space id \\d+ page no \\d+ n bits \\d+ (index \\S+ of table \\S+) trx id \\d+ (.*waiting)");

    private InnoDbMonitor() {
    }

    static Connection root(MariaDBContainer<?> database) throws SQLException {
        return DriverManager.getConnection(database.getJdbcUrl(), "root", database.getPassword());
    }

    static String status(MariaDBContainer<?> database) throws SQLException {
        try (var connection = root(database);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SHOW ENGINE INNODB STATUS")) {
            assertThat(rows.next()).isTrue();
            return rows.getString("Status");
        }
    }

    /** 제목 줄 다음의 구분선부터 다음 구분선 앞까지. 없으면 빈 문자열. */
    static String section(String status, String title) {
        var lines = status.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].equals(title) && i + 1 < lines.length && lines[i + 1].matches("-+")) {
                var body = new StringBuilder();
                for (int j = i + 2; j < lines.length && !lines[j].matches("-+"); j++) {
                    body.append(lines[j]).append('\n');
                }
                return body.toString();
            }
        }
        return "";
    }

    /** 외래 키 오류 기록에서 외래 키가 쓰는 자식 테이블 쪽 인덱스 이름. */
    static String childIndex(String foreignKeyError) {
        var matcher = CHILD_INDEX.matcher(foreignKeyError);
        return matcher.find() ? matcher.group(1) : null;
    }

    /** 외래 키 오류 기록 중 인덱스·제약을 말하는 줄만. 튜플 값(16진수 덤프)은 뺀다. */
    static List<String> describingLines(String foreignKeyError) {
        List<String> lines = new ArrayList<>();
        for (String line : foreignKeyError.split("\n")) {
            if (line.contains("CONSTRAINT") || line.contains("in index") || line.contains("Foreign key constraint")) {
                lines.add(line.strip());
            }
        }
        return lines;
    }

    /** TRANSACTIONS 절에서 기다리는 잠금(인덱스·테이블·모드). trx id는 뺀다. */
    static List<String> waitingLocks(String status) {
        List<String> locks = new ArrayList<>();
        var matcher = WAITING_LOCK.matcher(section(status, "TRANSACTIONS"));
        while (matcher.find()) {
            locks.add(matcher.group(1) + " " + matcher.group(2));
        }
        return locks;
    }
}
