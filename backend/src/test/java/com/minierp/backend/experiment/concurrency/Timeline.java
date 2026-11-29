package com.minierp.backend.experiment.concurrency;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.sql.DataSource;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 동시 요청의 시간축 기록. 테스트에서만 DataSource를 감싸고 요청 필터를 끼운다. 운영 코드는 바꾸지 않는다.
 * 요청 표시가 있는 스레드의 JDBC 호출만 남기므로 준비·검증 조회는 섞이지 않는다.
 */
final class Timeline {
    static final String HEADER = "X-Exp-Request";
    private static final ThreadLocal<String> REQUEST = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> PAUSED = new ThreadLocal<>();
    private static final Queue<Event> EVENTS = new ConcurrentLinkedQueue<>();
    private static final AtomicLong CONNECTIONS = new AtomicLong();
    /** 0보다 크면 요청마다 첫 행 잠금을 얻은 직후 그 시간만큼 멈춘다. 두 요청이 겹치게 만드는 장치다. */
    static volatile long pauseAfterFirstLockMillis;

    private static final Set<String> ROW_LOCKS = Set.of("user_lock", "document_lock");
    private static final Set<String> CAPTURED_COLUMNS = Set.of("status", "available", "last_seq", "count(*)");

    private Timeline() {
    }

    static final class Event {
        final long nanos;
        final String request;
        final long connection;
        final String step;
        final String sql;
        Double millis;
        Long rows;
        String note = "";
        final List<String> read = new ArrayList<>();
        Integer errorCode;

        Event(long nanos, String request, long connection, String step, String sql) {
            this.nanos = nanos;
            this.request = request;
            this.connection = connection;
            this.step = step;
            this.sql = sql;
        }
    }

    static void mark(String request, String step, String note) {
        var event = new Event(System.nanoTime(), request, 0, step, "");
        event.note = note;
        EVENTS.add(event);
    }

    /** 서블릿 요청이 아닌 스레드(옛 구조 재현)에서 같은 방식으로 기록할 때 쓴다. */
    static <T> T as(String request, java.util.function.Supplier<T> work) {
        REQUEST.set(request);
        try {
            return work.get();
        } finally {
            REQUEST.remove();
            PAUSED.remove();
        }
    }

    static List<Event> drain() {
        List<Event> events = new ArrayList<>();
        for (Event event = EVENTS.poll(); event != null; event = EVENTS.poll()) {
            events.add(event);
        }
        events.sort((a, b) -> Long.compare(a.nanos, b.nanos));
        return events;
    }

    static String classify(String sql) {
        if (sql.contains("for update")) {
            if (sql.startsWith("select id from users")) {
                return "user_lock";
            }
            if (sql.startsWith("select id from approval_documents")) {
                return "document_lock";
            }
            if (sql.contains("from doc_no_sequences")) {
                return "number_lock";
            }
            return "other_lock";
        }
        if (sql.startsWith("insert into doc_no_sequences")) {
            return "number_upsert";
        }
        if (sql.startsWith("update doc_no_sequences")) {
            return "number_update";
        }
        if (sql.startsWith("update approval_lines set status=?,acted_at")) {
            return "line_action_update";
        }
        if (sql.startsWith("update approval_lines")) {
            return "next_line_update";
        }
        if (sql.startsWith("update approval_documents set status=")) {
            return "document_version_update";
        }
        if (sql.startsWith("update approval_documents")) {
            return "document_update";
        }
        if (sql.startsWith("insert into leave_ledger")) {
            return "ledger_insert";
        }
        if (sql.startsWith("insert into notifications")) {
            return "notification_insert";
        }
        if (sql.startsWith("insert into approval_histories")) {
            return "history_insert";
        }
        if (sql.startsWith("insert into approval_lines")) {
            return "line_insert";
        }
        if (sql.startsWith("select count(*) from approval_lines where document_id")) {
            return "permission_check";
        }
        if (sql.contains("coalesce(sum(days),0) as available")) {
            return "balance_read";
        }
        if (sql.startsWith("select * from approval_lines where document_id")) {
            return "lines_read";
        }
        if (sql.startsWith("select d.*,f.code as form_code")) {
            return "document_read";
        }
        if (sql.contains("from leave_requests l join approval_documents d")) {
            return "overlap_read";
        }
        String verb = sql.split(" ", 2)[0];
        return switch (verb) {
            case "select", "with" -> "other_read";
            case "insert", "update", "delete" -> "other_write";
            default -> "other";
        };
    }

    /** 잠금 때문에 기다릴 수 있는 문장. 가장 오래 걸린 문장을 잠금 대기의 상한으로 쓴다. */
    static boolean canWait(String step) {
        return step.endsWith("_lock") || step.endsWith("_update") || step.endsWith("_insert")
                || step.equals("number_upsert") || step.equals("other_write") || step.equals("commit");
    }

    private static Object call(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(Timeline.class.getClassLoader(), new Class<?>[] {type}, handler));
    }

    static DataSource trace(DataSource source) {
        return (DataSource) Proxy.newProxyInstance(Timeline.class.getClassLoader(),
                new Class<?>[] {DataSource.class, AutoCloseable.class}, (p, m, a) -> {
                    if (m.getName().equals("close")) {
                        if (source instanceof AutoCloseable closeable) {
                            closeable.close();
                        }
                        return null;
                    }
                    Object value = call(source, m, a);
                    return value instanceof Connection connection ? connection(connection) : value;
                });
    }

    private static Connection connection(Connection connection) {
        long id = CONNECTIONS.incrementAndGet();
        return proxy(Connection.class, (p, m, a) -> {
            String request = REQUEST.get();
            String name = m.getName();
            if (request != null && name.equals("setAutoCommit") && Boolean.FALSE.equals(a[0])) {
                Object value = call(connection, m, a);
                var event = new Event(System.nanoTime(), request, id, "tx_begin", "");
                event.note = "isolation=" + switch (connection.getTransactionIsolation()) {
                    case Connection.TRANSACTION_READ_COMMITTED -> "READ_COMMITTED";
                    case Connection.TRANSACTION_REPEATABLE_READ -> "REPEATABLE_READ";
                    default -> Integer.toString(connection.getTransactionIsolation());
                };
                EVENTS.add(event);
                return value;
            }
            if (request != null && (name.equals("commit") || name.equals("rollback"))) {
                return timed(request, id, name, "", () -> call(connection, m, a), null);
            }
            Object value = call(connection, m, a);
            if (value instanceof Statement statement) {
                return statement(statement, id, a != null && a.length > 0 && a[0] instanceof String sql ? sql : null);
            }
            return value;
        });
    }

    private interface Work {
        Object run() throws Throwable;
    }

    private static Object timed(String request, long connection, String step, String sql, Work work,
                                Statement statement) throws Throwable {
        long start = System.nanoTime();
        try {
            Object value = work.run();
            long end = System.nanoTime();
            var event = new Event(end, request, connection, step, sql);
            event.millis = (end - start) / 1e6;
            if (value instanceof Integer || value instanceof Long) {
                event.rows = ((Number) value).longValue();
            } else if (Boolean.FALSE.equals(value) && statement != null) {
                event.rows = (long) statement.getUpdateCount();
            }
            EVENTS.add(event);
            if (value instanceof ResultSet rs) {
                value = result(rs, event);
            }
            pause(request, step);
            return value;
        } catch (SQLException failure) {
            long end = System.nanoTime();
            var event = new Event(end, request, connection, step, sql);
            event.millis = (end - start) / 1e6;
            event.errorCode = failure.getErrorCode();
            event.note = "SQL error " + failure.getErrorCode() + " state=" + failure.getSQLState() + " "
                    + failure.getClass().getSimpleName() + ": " + failure.getMessage();
            EVENTS.add(event);
            throw failure;
        }
    }

    private static void pause(String request, String step) throws InterruptedException {
        long millis = pauseAfterFirstLockMillis;
        if (millis > 0 && ROW_LOCKS.contains(step) && PAUSED.get() == null) {
            PAUSED.set(true);
            Thread.sleep(millis);
            mark(request, "forced_pause_end", millis + "ms after " + step);
        }
    }

    private static Statement statement(Statement statement, long connection, String prepared) {
        Class<? extends Statement> type = statement instanceof PreparedStatement
                ? PreparedStatement.class : Statement.class;
        return (Statement) Proxy.newProxyInstance(Timeline.class.getClassLoader(), new Class<?>[] {type},
                (p, m, a) -> {
                    String request = REQUEST.get();
                    String name = m.getName();
                    boolean executing = name.equals("execute") || name.equals("executeQuery")
                            || name.equals("executeUpdate") || name.equals("executeLargeUpdate");
                    if (request == null || !executing) {
                        return call(statement, m, a);
                    }
                    String sql = (prepared != null ? prepared : (String) a[0]).replaceAll("\\s+", " ").trim()
                            .toLowerCase(Locale.ROOT);
                    return timed(request, connection, classify(sql), sql, () -> call(statement, m, a), statement);
                });
    }

    /** 상태·잔여처럼 판단 근거가 되는 열은 애플리케이션이 실제로 읽은 값을 남긴다. */
    private static ResultSet result(ResultSet rs, Event event) {
        return proxy(ResultSet.class, (p, m, a) -> {
            Object value = call(rs, m, a);
            if (m.getName().startsWith("get") && a != null && a.length > 0 && a[0] instanceof Integer index
                    && !m.getName().equals("getMetaData") && value != null) {
                String label = rs.getMetaData().getColumnLabel(index).toLowerCase(Locale.ROOT);
                if (CAPTURED_COLUMNS.contains(label)) {
                    event.read.add(label + "=" + value);
                }
            }
            return value;
        });
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Instrumentation {
        @Bean
        static BeanPostProcessor tracedDataSource() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    return bean instanceof DataSource source ? trace(source) : bean;
                }
            };
        }

        @Bean
        FilterRegistrationBean<OncePerRequestFilter> timelineFilter() {
            var filter = new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                                FilterChain chain) throws ServletException, IOException {
                    String label = request.getHeader(HEADER);
                    if (label == null) {
                        chain.doFilter(request, response);
                        return;
                    }
                    REQUEST.set(label);
                    mark(label, "request_start", request.getMethod() + " " + request.getRequestURI());
                    try {
                        chain.doFilter(request, response);
                    } finally {
                        mark(label, "response", "status=" + response.getStatus());
                        REQUEST.remove();
                        PAUSED.remove();
                    }
                }
            };
            var registration = new FilterRegistrationBean<OncePerRequestFilter>(filter);
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return registration;
        }
    }
}
