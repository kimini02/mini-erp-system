package com.minierp.backend.experiment.concurrency;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 문서 하나에 딸린 행 전체. 롤백 확인은 행 단위로, 정합성 확인은 건수로 한다. */
record DocumentSnapshot(Map<String, Object> document, List<Map<String, Object>> lines,
                        List<Map<String, Object>> ledger, List<Map<String, Object>> histories,
                        List<Map<String, Object>> notifications) {

    static DocumentSnapshot read(JdbcTemplate jdbc, long id) {
        return new DocumentSnapshot(
                jdbc.queryForMap("SELECT * FROM approval_documents WHERE id=?", id),
                jdbc.queryForList("SELECT * FROM approval_lines WHERE document_id=? ORDER BY id", id),
                jdbc.queryForList("SELECT * FROM leave_ledger WHERE document_id=? ORDER BY id", id),
                jdbc.queryForList("SELECT * FROM approval_histories WHERE document_id=? ORDER BY id", id),
                jdbc.queryForList("SELECT * FROM notifications WHERE document_id=? ORDER BY id", id));
    }

    String status() {
        return (String) document.get("status");
    }

    long ledgerCount(String type) {
        return ledger.stream().filter(row -> type.equals(row.get("entry_type"))).count();
    }

    long historyCount(String action) {
        return histories.stream().filter(row -> action.equals(row.get("action"))).count();
    }

    long notificationCount(String type) {
        return notifications.stream().filter(row -> type.equals(row.get("type"))).count();
    }

    List<String> approverStatuses() {
        return lines.stream().filter(row -> "APPROVER".equals(row.get("line_kind")))
                .map(row -> String.valueOf(row.get("status"))).toList();
    }

    Map<String, Object> summary() {
        var result = new LinkedHashMap<String, Object>();
        result.put("document", document.get("id"));
        result.put("status", status());
        result.put("version", document.get("version"));
        result.put("docNo", document.get("doc_no"));
        result.put("approverLines", approverStatuses());
        result.put("reserve", ledgerCount("RESERVE"));
        result.put("use", ledgerCount("USE"));
        result.put("release", ledgerCount("RELEASE"));
        result.put("histories", histories.stream().map(row -> row.get("action")).toList());
        result.put("notifications", notifications.stream().map(row -> row.get("type")).toList());
        return result;
    }

    /** 문서 상태에서 따라 나와야 하는 줄·원장·이력·알림이 모두 맞는지 본다. 어긋난 항목 이름을 돌려준다. */
    List<String> inconsistencies(boolean leave) {
        var found = new java.util.ArrayList<String>();
        int approve = status().equals("APPROVED") ? 1 : 0;
        int withdraw = status().equals("WITHDRAWN") ? 1 : 0;
        int submitted = status().equals("DRAFT") ? 0 : 1;
        expect(found, "SUBMIT 이력", submitted, historyCount("SUBMIT"));
        expect(found, "APPROVE 이력", approve, historyCount("APPROVE"));
        expect(found, "WITHDRAW 이력", withdraw, historyCount("WITHDRAW"));
        expect(found, "승인 요청 알림", submitted, notificationCount("APPROVAL_REQUESTED"));
        expect(found, "승인 알림", approve, notificationCount("APPROVED"));
        expect(found, "회수 알림", withdraw, notificationCount("WITHDRAWN"));
        // 규칙 결재선의 임시 저장 문서는 줄이 없고, 직접 지정한 문서는 WAITING 줄이 있다.
        var expectedLines = status().equals("DRAFT")
                ? approverStatuses().stream().map(ignored -> "WAITING").toList()
                : List.of(status().equals("APPROVED") ? "APPROVED" : "PENDING");
        if (!approverStatuses().equals(expectedLines)) {
            found.add("결재 줄 " + approverStatuses() + " (기대 " + expectedLines + ")");
        }
        if (submitted == 1 && document.get("doc_no") == null) {
            found.add("문서번호 없음");
        }
        if (leave) {
            expect(found, "RESERVE", submitted, ledgerCount("RESERVE"));
            expect(found, "USE", approve, ledgerCount("USE"));
            expect(found, "RELEASE", approve + withdraw, ledgerCount("RELEASE"));
        }
        return found;
    }

    private static void expect(List<String> found, String name, long expected, long actual) {
        if (expected != actual) {
            found.add(name + " " + actual + "건 (기대 " + expected + ")");
        }
    }
}
