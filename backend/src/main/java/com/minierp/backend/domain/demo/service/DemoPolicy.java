package com.minierp.backend.domain.demo.service;

import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import java.util.List;

/**
 * 시연 사용자가 할 수 있는 요청을 한 곳에 모은 허용 목록.
 * 허용 목록 밖의 쓰기(POST·PUT·PATCH·DELETE)는 모두 막고, 조회 중 비용이 큰 것만 따로 막는다.
 */
@Component
public class DemoPolicy {
    public enum Reason {
        MAIL("모르는 주소로 메일이 나가지 않게 (보안)"),
        SECURITY("다른 방문자와 운영 데이터를 지키려고 (보안)"),
        COST("서버 한 대(t3.small)의 CPU를 아끼려고 (비용)"),
        SCOPE("시연에서 보여 주는 흐름만 열어 두었어요");
        private final String text;
        Reason(String text) {
            this.text = text;
        }

        public String text() {
            return text;
        }
    }

    public enum Kind {
        /** 시연 제어·미리보기처럼 쓰기 횟수에 세지 않는 요청 */
        FREE,
        /** 쓰기 횟수(공간당 50번)에 세는 허용된 쓰기 */
        COUNTED,
        BLOCKED
    }

    public record Decision(Kind kind, Reason reason) {
    }

    private record Rule(String method, String pattern) {
    }

    private static final AntPathMatcher PATHS = new AntPathMatcher();
    // 허용 쓰기: 출근·퇴근, 결재 문서 임시 저장·수정·상신·승인·반려·회수, 업무 이동, 알림 읽음
    private static final List<Rule> ALLOWED_WRITES = List.of(
            new Rule("POST", "/api/v1/attendance/clock-in"),
            new Rule("POST", "/api/v1/attendance/clock-out"),
            new Rule("POST", "/api/v1/approval-documents"),
            new Rule("PUT", "/api/v1/approval-documents/*"),
            new Rule("POST", "/api/v1/approval-documents/*/submit"),
            new Rule("POST", "/api/v1/approval-documents/*/approve"),
            new Rule("POST", "/api/v1/approval-documents/*/reject"),
            new Rule("POST", "/api/v1/approval-documents/*/withdraw"),
            new Rule("POST", "/api/v1/tasks/*/move"),
            new Rule("PATCH", "/api/v1/notifications/*/read"),
            new Rule("POST", "/api/v1/notifications/read-all"));
    // 요청 방식은 POST지만 아무것도 저장하지 않는 미리보기
    private static final List<Rule> PREVIEWS = List.of(
            new Rule("POST", "/api/v1/approval-documents/line-preview"),
            new Rule("POST", "/api/v1/approval-forms/*/line-preview"),
            new Rule("POST", "/api/v1/leave/days-preview"));
    // 조회지만 서버를 오래 쓰는 것
    private static final List<Rule> BLOCKED_READS = List.of(
            new Rule("GET", "/api/v1/attendance/monthly/export"));
    private static final List<Rule> MAIL = List.of(
            new Rule("POST", "/api/v1/users"),
            new Rule("POST", "/api/v1/users/*/invitation"));
    private static final List<Rule> COST = List.of(
            new Rule("POST", "/api/v1/attendance/rejudge"),
            new Rule("GET", "/api/v1/attendance/monthly/export"));
    private static final List<String> SECURITY = List.of(
            "/api/v1/me/**", "/api/v1/users/**", "/api/v1/roles/**", "/api/v1/menus/**",
            "/api/v1/departments/**", "/api/v1/holidays/**", "/api/v1/positions/**", "/api/v1/work-schedules/**",
            "/api/v1/approval-forms/**", "/api/v1/leave/admin/**");

    public Decision decide(String method, String path) {
        if (PATHS.match("/api/v1/demo/**", path)) {
            return new Decision(Kind.FREE, null);
        }
        if (matches(PREVIEWS, method, path)) {
            return new Decision(Kind.FREE, null);
        }
        if (matches(ALLOWED_WRITES, method, path)) {
            return new Decision(Kind.COUNTED, null);
        }
        if (matches(BLOCKED_READS, method, path)) {
            return new Decision(Kind.BLOCKED, reason(method, path));
        }
        if (isWrite(method)) {
            return new Decision(Kind.BLOCKED, reason(method, path));
        }
        return new Decision(Kind.FREE, null);
    }

    private static Reason reason(String method, String path) {
        if (matches(MAIL, method, path)) {
            return Reason.MAIL;
        }
        if (matches(COST, method, path)) {
            return Reason.COST;
        }
        if (SECURITY.stream().anyMatch(pattern -> PATHS.match(pattern, path))) {
            return Reason.SECURITY;
        }
        return Reason.SCOPE;
    }

    private static boolean matches(List<Rule> rules, String method, String path) {
        return rules.stream().anyMatch(rule -> rule.method.equals(method) && PATHS.match(rule.pattern, path));
    }

    private static boolean isWrite(String method) {
        return method.equals("POST") || method.equals("PUT") || method.equals("PATCH") || method.equals("DELETE");
    }
}
