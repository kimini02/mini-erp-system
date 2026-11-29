package com.minierp.backend.global.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.minierp.backend.global.response.ErrorResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.HandlerMapping;

import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLTransactionRollbackException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 잠금 충돌(1213·1205)만 409가 되고, 나머지 DB 오류는 기존 500 응답·로그 그대로인지 확인한다. */
class LockConflictHandlerTest {
    private static final String PATTERN = "/api/v1/approval-documents/{id}/approve";
    private static final String PATH = "/api/v1/approval-documents/4242/approve";

    private final GlobalExceptionHandler handler =
            new GlobalExceptionHandler(Clock.fixed(Instant.parse("2026-04-06T00:00:00Z"), ZoneOffset.UTC));
    private final Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void attach() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
        appender.stop();
    }

    private static MockHttpServletRequest request(boolean mapped) {
        var request = new MockHttpServletRequest("POST", PATH);
        if (mapped) {
            request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, PATTERN);
        }
        return request;
    }

    /** JdbcTemplate이 실제로 만든 예외 모양: 1213은 CannotAcquireLockException, 1205는 UncategorizedSQLException. */
    private static DataAccessException deadlock() {
        return new CannotAcquireLockException("PreparedStatementCallback; SQL [UPDATE approval_lines SET status=?]",
                new SQLTransactionRollbackException("Deadlock found when trying to get lock", "40001", 1213));
    }

    private static DataAccessException lockWaitTimeout() {
        return new UncategorizedSQLException("PreparedStatementCallback", "UPDATE approval_lines SET status=?",
                new SQLException("Lock wait timeout exceeded; try restarting transaction", "HY000", 1205));
    }

    @Test
    void deadlockAndLockWaitTimeoutAnswerConflictWithOneWarnLineEach() {
        for (var exception : List.of(deadlock(), lockWaitTimeout())) {
            ResponseEntity<ErrorResponse> response = handler.handleDataAccess(exception, request(true));
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(response.getBody().getError().getCode()).isEqualTo("LOCK_CONFLICT");
            assertThat(response.getBody().getError().getMessage())
                    .isEqualTo("다른 요청과 겹쳤습니다. 잠시 후 다시 시도해 주세요.");
        }
        assertThat(appender.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN, Level.WARN);
        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                "Lock conflict answered with 409 mariadbError=1213 method=POST path=" + PATTERN,
                "Lock conflict answered with 409 mariadbError=1205 method=POST path=" + PATTERN);
        assertThat(appender.list).allMatch(event -> event.getThrowableProxy() == null);
    }

    @Test
    void lockConflictWithoutMappedPatternDoesNotLogActualPath() {
        handler.handleDataAccess(deadlock(), request(false));
        assertThat(appender.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
                .isEqualTo("Lock conflict answered with 409 mariadbError=1213 method=POST path=unknown");
    }

    @Test
    void otherDataAccessErrorsKeepTheExistingServerErrorResponseAndLog() {
        var others = List.<DataAccessException>of(
                new DataIntegrityViolationException("fk",
                        new SQLIntegrityConstraintViolationException("fk", "23000", 1452)),
                new DuplicateKeyException("dup", new SQLIntegrityConstraintViolationException("dup", "23000", 1062)),
                new UncategorizedSQLException("task", "SELECT 1", new SQLException("other", "HY000", 1105)),
                new QueryTimeoutException("statement timeout"));
        for (var exception : others) {
            appender.list.clear();
            var expected = handler.handleException(exception, request(true));
            var expectedLog = List.copyOf(appender.list);
            appender.list.clear();
            var actual = handler.handleDataAccess(exception, request(true));
            assertThat(actual.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR)
                    .isEqualTo(expected.getStatusCode());
            assertThat(actual.getBody()).usingRecursiveComparison().isEqualTo(expected.getBody());
            assertThat(appender.list).singleElement().satisfies(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                assertThat(event.getFormattedMessage()).isEqualTo(expectedLog.get(0).getFormattedMessage())
                        .isEqualTo("Unhandled server error method=POST path=" + PATH);
                assertThat(event.getThrowableProxy().getClassName()).isEqualTo(exception.getClass().getName());
            });
        }
    }
}
