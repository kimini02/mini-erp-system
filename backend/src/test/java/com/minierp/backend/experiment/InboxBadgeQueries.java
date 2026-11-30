package com.minierp.backend.experiment;

import com.minierp.backend.domain.approval.repository.InboxRepository;
import com.minierp.backend.global.exception.ErrorCode;
import com.minierp.backend.global.persistence.SqlStore;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static com.minierp.backend.global.persistence.SqlStore.map;
import static org.assertj.core.api.Assertions.assertThat;

/** 배지 조회의 비교 대상. 운영 코드를 바꾸지 않고 실험에서만 SQL을 바꿔 실행한다. */
final class InboxBadgeQueries {
    private InboxBadgeQueries() {
    }

    static final List<String> BOXES = List.of("todo", "in-progress", "done", "mine", "drafts", "reference");

    /** e799f38 InboxRepository.counts()의 SQL. 문자 하나까지 같은지 해시로 확인한다. */
    private static final String LEGACY_SHA256 = "412210589f161efcdfb8a0324c62772a7caf8c02b4b0f12f4d044d47bca32720";

    static final String LEGACY = "SELECT " + String.join(",", BOXES.stream()
            .map(box -> "(SELECT COUNT(*) FROM approval_documents d WHERE " + condition(box) + ") AS `" + box + "`")
            .toList());

    /** 결재선을 결재자로 한 번 거른 뒤 함별로 나눠 센다. 기안자 두 함은 문서에서 한 번에 센다. */
    static final String REWRITE = """
            SELECT from_lines.todo,from_lines.`in-progress`,from_lines.done,own.mine,own.drafts,from_lines.reference
            FROM (SELECT
                    COUNT(DISTINCT CASE WHEN l.line_kind='APPROVER' AND l.status='PENDING'
                          AND d.status='IN_PROGRESS' THEN d.id END) AS todo,
                    COUNT(DISTINCT CASE WHEN l.line_kind='APPROVER' AND l.status='APPROVED'
                          AND d.status='IN_PROGRESS' THEN d.id END) AS `in-progress`,
                    COUNT(DISTINCT CASE WHEN l.line_kind='APPROVER'
                          AND d.status IN ('APPROVED','REJECTED') THEN d.id END) AS done,
                    COUNT(DISTINCT CASE WHEN l.line_kind='REFERENCE' THEN d.id END) AS reference
                  FROM approval_lines l JOIN approval_documents d ON d.id=l.document_id
                  WHERE l.approver_id=:actor) AS from_lines
            CROSS JOIN (SELECT COALESCE(SUM(m.status<>'DRAFT'),0) AS mine,
                    COALESCE(SUM(m.status='DRAFT'),0) AS drafts
                  FROM approval_documents m WHERE m.drafter_id=:actor) AS own
            """;

    enum Variant {
        CURRENT, LEGACY6, REWRITE6;

        static Variant of(String name) {
            return switch (name) {
                case "current" -> CURRENT;
                case "legacy" -> LEGACY6;
                case "rewrite" -> REWRITE6;
                default -> throw new IllegalArgumentException("inbox.badge: current, legacy, rewrite 중 하나");
            };
        }

        Map<String, Object> counts(SqlStore db, InboxRepository repository, long actor) {
            if (this == CURRENT) {
                return repository.counts(actor);
            }
            return db.one(this == LEGACY6 ? legacySql() : InboxBadgeQueries.REWRITE, map("actor", actor),
                    ErrorCode.USER_NOT_FOUND);
        }

        /** 현재 채택안은 대기함만 돌려준다. 나머지 두 안은 여섯 숫자를 모두 돌려줘야 한다. */
        List<String> comparedBoxes() {
            return this == CURRENT ? List.of("todo") : BOXES;
        }
    }

    static String legacySql() {
        assertThat(InboxReadMeasurements.sha256(LEGACY.getBytes(StandardCharsets.UTF_8)))
                .as("e799f38의 배지 SQL").isEqualTo(LEGACY_SHA256);
        return LEGACY;
    }

    private static String condition(String box) {
        return switch (box) {
            case "todo" ->
                    "d.status='IN_PROGRESS' AND EXISTS(SELECT 1 FROM approval_lines l WHERE l.approver_id=:actor AND l.status='PENDING' AND l.document_id=d.id AND l.line_kind='APPROVER')";
            case "in-progress" ->
                    "d.status='IN_PROGRESS' AND EXISTS(SELECT 1 FROM approval_lines l WHERE l.approver_id=:actor AND l.status='APPROVED' AND l.document_id=d.id AND l.line_kind='APPROVER')";
            case "done" ->
                    "d.status IN ('APPROVED','REJECTED') AND EXISTS(SELECT 1 FROM approval_lines l WHERE l.approver_id=:actor AND l.document_id=d.id AND l.line_kind='APPROVER')";
            case "mine" -> "d.drafter_id=:actor AND d.status<>'DRAFT'";
            case "drafts" -> "d.drafter_id=:actor AND d.status='DRAFT'";
            case "reference" ->
                    "EXISTS(SELECT 1 FROM approval_lines l WHERE l.approver_id=:actor AND l.document_id=d.id AND l.line_kind='REFERENCE')";
            default -> throw new IllegalArgumentException(box);
        };
    }
}
