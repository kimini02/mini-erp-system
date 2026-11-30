package com.minierp.backend.experiment;

import com.minierp.backend.domain.approval.repository.InboxRepository;
import com.minierp.backend.global.persistence.SqlStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.minierp.backend.global.persistence.SqlStore.number;
import static org.assertj.core.api.Assertions.assertThat;

/** 비교 대상의 숫자가 변경 전 배지와 같은지 모든 사원과 합성 데이터에 없는 경계 사례로 확인한다. */
final class InboxBadgeEquivalence {
    private static final long ACTOR = InboxExperimentData.EMPLOYEE;
    private static final long OTHER = InboxExperimentData.LEADER;

    private InboxBadgeEquivalence() {
    }

    record Result(List<String> comparedBoxes, int comparedUsers, String comparedValuesSha256,
                  Map<String, Long> edgeActorBefore, Map<String, Long> edgeActorAfter,
                  Map<String, Long> unknownActor) {
    }

    static Result verify(DataSource dataSource, InboxBadgeQueries.Variant variant,
                         Consumer<InboxRepository> configure) throws SQLException {
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                var session = new SingleConnectionDataSource(connection, true);
                var jdbc = new JdbcTemplate(session);
                var db = new SqlStore(new NamedParameterJdbcTemplate(session));
                var repository = new InboxRepository(db);
                configure.accept(repository);
                var users = jdbc.queryForList("SELECT id FROM users ORDER BY id", Long.class);
                var values = new StringBuilder();
                for (long user : users) {
                    values.append(user).append(compare(variant, db, repository, user)).append('\n');
                }
                var before = compare(variant, db, repository, ACTOR);
                insertEdgeCases(jdbc);
                var after = compare(variant, db, repository, ACTOR);
                var expected = Map.of("todo", 1L, "in-progress", 1L, "done", 2L, "mine", 1L, "drafts", 1L,
                        "reference", 2L);
                for (String box : variant.comparedBoxes()) {
                    assertThat(after.get(box) - before.get(box)).as(box).isEqualTo(expected.get(box));
                }
                var unknown = compare(variant, db, repository, 999_999L);
                assertThat(unknown.values()).containsOnly(0L);
                return new Result(variant.comparedBoxes(), users.size(),
                        InboxReadMeasurements.sha256(values.toString().getBytes(StandardCharsets.UTF_8)),
                        before, after, unknown);
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }
    }

    private static Map<String, Long> compare(InboxBadgeQueries.Variant variant, SqlStore db,
                                             InboxRepository repository, long actor) {
        var legacy = InboxBadgeQueries.Variant.LEGACY6.counts(db, repository, actor);
        var candidate = variant.counts(db, repository, actor);
        assertThat(candidate.keySet()).containsExactlyInAnyOrderElementsOf(variant.comparedBoxes());
        Map<String, Long> result = new LinkedHashMap<>();
        for (String box : variant.comparedBoxes()) {
            assertThat(number(candidate, box)).as("actor=%d box=%s", actor, box).isEqualTo(number(legacy, box));
            result.put(box, number(candidate, box));
        }
        return result;
    }

    /** 같은 문서의 중복 결재 줄·참조 줄, 임시 저장·회수 문서의 결재 줄, 건너뛴 줄. */
    private static void insertEdgeCases(JdbcTemplate jdbc) {
        List<Object[]> documents = new ArrayList<>();
        documents.add(new Object[] {900001L, OTHER, "IN_PROGRESS"});
        documents.add(new Object[] {900002L, OTHER, "APPROVED"});
        documents.add(new Object[] {900003L, ACTOR, "DRAFT"});
        documents.add(new Object[] {900004L, ACTOR, "WITHDRAWN"});
        documents.add(new Object[] {900005L, OTHER, "REJECTED"});
        for (var document : documents) {
            assertThat(jdbc.update("""
                    INSERT INTO approval_documents(id,form_id,drafter_id,drafter_dept_id,title,status,created_at)
                    SELECT ?,(SELECT MIN(id) FROM approval_forms),id,department_id,'경계 사례',?,CURRENT_TIMESTAMP(6)
                    FROM users WHERE id=?
                    """, document[0], document[2], document[1])).isOne();
        }
        line(jdbc, 900001, 1, "APPROVER", "APPROVED");
        line(jdbc, 900001, 2, "APPROVER", "PENDING");
        line(jdbc, 900002, 1, "APPROVER", "APPROVED");
        line(jdbc, 900002, 2, "APPROVER", "APPROVED");
        line(jdbc, 900002, 3, "REFERENCE", null);
        line(jdbc, 900003, 1, "APPROVER", "WAITING");
        line(jdbc, 900003, 2, "REFERENCE", null);
        line(jdbc, 900003, 3, "REFERENCE", null);
        line(jdbc, 900004, 1, "APPROVER", "PENDING");
        line(jdbc, 900005, 1, "APPROVER", "SKIPPED");
    }

    private static void line(JdbcTemplate jdbc, long document, int order, String kind, String status) {
        jdbc.update("""
                INSERT INTO approval_lines(document_id,step_order,line_kind,approver_id,approver_name,
                  approver_title,approver_dept,source,status)
                VALUES (?,?,?,?,'경계 사원','사원','실험팀','FORM',?)
                """, document, order, kind, ACTOR, status);
    }
}
