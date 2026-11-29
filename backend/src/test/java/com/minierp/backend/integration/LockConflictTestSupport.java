package com.minierp.backend.integration;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.minierp.backend.domain.user.entity.User;
import com.minierp.backend.domain.user.entity.UserRole;
import com.minierp.backend.global.exception.GlobalExceptionHandler;
import com.minierp.backend.support.ApprovalApiTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 잠금 충돌 응답 테스트의 공통 준비: 일반 품의 결재선 직접 지정, 문서 행 스냅샷, 예외 처리기 로그 수집. */
abstract class LockConflictTestSupport extends ApprovalApiTestSupport {
    static final String APPROVE_PATTERN = "/api/v1/approval-documents/{id}/approve";
    static final String CONFLICT_MESSAGE = "다른 요청과 겹쳤습니다. 잠시 후 다시 시도해 주세요.";

    final ListAppender<ILoggingEvent> handlerLog = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @BeforeEach
    void attachHandlerLog() {
        handlerLog.start();
        logger.addAppender(handlerLog);
    }

    @AfterEach
    void detachHandlerLog() {
        logger.detachAppender(handlerLog);
        handlerLog.stop();
    }

    record Person(User user, String token) {
    }

    Person person(String name) {
        var created = user(name, UserRole.USER);
        return new Person(created, token(created));
    }

    /** 결재자를 순서대로 직접 지정한 일반 품의를 올린다. */
    long submittedGeneral(Person drafter, Person... approvers) throws Exception {
        var line = java.util.Arrays.stream(approvers)
                .map(approver -> Map.of("userId", approver.user().getId(), "lineKind", "APPROVER")).toList();
        long id = data(postAs("/api/v1/approval-documents", drafter.token(), Map.of("formCode", "GENERAL",
                "title", "잠금 충돌 검증", "body", Map.of("content", "검증"), "line", line))).path("id").asLong();
        data(postAs(path(id, "submit"), drafter.token(), null));
        return id;
    }

    static String path(long document, String action) {
        return "/api/v1/approval-documents/" + document + "/" + action;
    }

    /** 실패한 요청의 변경이 남지 않았는지 비교할 문서 한 건의 행. */
    Map<String, Object> rows(long document) {
        var rows = new LinkedHashMap<String, Object>();
        rows.put("document", jdbc.queryForMap(
                "SELECT status,current_step,version,completed_at,updated_at FROM approval_documents WHERE id=?",
                document));
        rows.put("lines", jdbc.queryForList(
                "SELECT id,status,acted_at,comment FROM approval_lines WHERE document_id=? ORDER BY step_order",
                document));
        rows.put("histories", jdbc.queryForList(
                "SELECT actor_id,action FROM approval_histories WHERE document_id=? ORDER BY id", document));
        rows.put("notifications", jdbc.queryForList(
                "SELECT user_id,type FROM notifications WHERE document_id=? ORDER BY id", document));
        return rows;
    }

    /** INNODB_TRX는 PROCESS 권한이 필요해 root로 본다. */
    JdbcTemplate monitor() {
        return new JdbcTemplate(new DriverManagerDataSource(DATABASE.getJdbcUrl(), "root", DATABASE.getPassword()));
    }

    List<ILoggingEvent> warnings() {
        return handlerLog.list.stream().filter(event -> event.getLevel() == ch.qos.logback.classic.Level.WARN)
                .toList();
    }

    List<ILoggingEvent> errors() {
        return handlerLog.list.stream().filter(event -> event.getLevel() == ch.qos.logback.classic.Level.ERROR)
                .toList();
    }
}
