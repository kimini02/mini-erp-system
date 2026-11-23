package com.minierp.backend.domain.approval.repository;

import com.minierp.backend.global.exception.*;
import com.minierp.backend.global.persistence.SqlStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import java.util.*;
import java.util.stream.Collectors;
import java.util.regex.Pattern;
import static com.minierp.backend.global.persistence.SqlStore.*;

@Repository
@RequiredArgsConstructor
public class InboxRepository {
    private final SqlStore db;
    private static final Pattern DOCUMENT_NUMBER = Pattern.compile("[A-Za-z0-9]{1,10}-[0-9]{4}-[0-9]{3,}");
    private static final List<String> BOXES = List.of("todo", "in-progress", "done", "mine", "drafts", "reference");
    private String condition(String box) {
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
            default -> throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        };
    }

    public String selectionSql(String box, String formCode, String query) {
        String where = condition(box);
        if (formCode != null && !formCode.isBlank()) {
            where += " AND f.code=:form";
        }
        if (query != null && !query.isBlank()) {
            where += documentNumberQuery(query) ? " AND d.doc_no LIKE :q ESCAPE '!'"
                    : " AND (d.title LIKE :q ESCAPE '!' OR d.doc_no LIKE :q ESCAPE '!')";
        }
        return
                " FROM approval_documents d JOIN approval_forms f ON f.id=d.form_id JOIN users u ON u.id=d.drafter_id JOIN positions p ON p.id=u.position_id JOIN departments dep ON dep.id=d.drafter_dept_id WHERE "
                + where;
    }

    public String pageSql(String box, String formCode, String query) {
        return
                "SELECT d.id,d.doc_no,d.title,d.status,d.submitted_at,d.updated_at,f.code,u.user_name,p.name AS position_name,dep.name AS department_name"
                + selectionSql(box, formCode, query) + " ORDER BY "
                + (box.equals("drafts") ? "d.updated_at" : "d.submitted_at")
                + " DESC,d.id DESC LIMIT :size OFFSET :offset";
    }

    private static boolean documentNumberQuery(String query) {
        return query != null && DOCUMENT_NUMBER.matcher(query).matches();
    }

    private static String searchPattern(String query) {
        if (query == null) {
            return null;
        }
        String literal = query.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return (documentNumberQuery(query) ? "" : "%") + literal + "%";
    }

    public Map<String, Object> search(long actor, String box, String formCode, String query, int page, int size) {
        var args = map("actor", actor, "form", formCode,
                "q", searchPattern(query),
                "size", size, "offset", (long) page * size);
        long total = db.count("SELECT COUNT(*)" + selectionSql(box, formCode, query), args);
        var documents = db.rows(pageSql(box, formCode, query), args);
        if (documents.isEmpty()) {
            return map("total", total, "content", documents, "lines", Map.of());
        }
        var ids = documents.stream().map(document -> number(document, "id")).toList();
        var lines = db.rows(
                "SELECT document_id,approver_name,approver_title,status FROM approval_lines WHERE document_id IN (:ids) AND line_kind='APPROVER' ORDER BY document_id,step_order",
                map("ids", ids))
                .stream()
                .collect(Collectors.groupingBy(line -> number(line, "document_id")));
        return map("total", total, "content", documents, "lines", lines);
    }

    public Map<String, Object> counts(long actor) {
        String query = BOXES.stream()
                .map(box -> "(SELECT COUNT(*) FROM approval_documents d WHERE " + condition(box) + ") AS `" + box + "`")
                .collect(Collectors.joining(","));
        return db.one("SELECT " + query, map("actor", actor), ErrorCode.USER_NOT_FOUND);
    }
}
