package com.minierp.backend.domain.assistant.repository;

import com.minierp.backend.domain.assistant.AssistantEnabled;
import com.minierp.backend.domain.assistant.service.AssistantRecord;
import com.minierp.backend.domain.assistant.service.FeedbackReason;
import com.minierp.backend.domain.assistant.tool.ToolRun;
import com.minierp.backend.global.persistence.SqlStore;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import static com.minierp.backend.global.persistence.SqlStore.map;

/**
 * 질문·도구 호출·토큰·지연·결과를 남긴다. 답 원문은 저장하지 않는다(D8).
 * 질문 처리가 끝난 뒤 한 번의 짧은 쓰기 트랜잭션으로 저장하므로, AI 응답을 기다리는 동안 DB 연결을 잡지 않는다.
 */
@AssistantEnabled
@Repository
@RequiredArgsConstructor
public class AssistantLogStore {
    private final SqlStore db;
    private final Clock clock;

    @Transactional
    public long save(AssistantRecord record, List<ToolRun> toolRuns) {
        long id = db.insert("""
            INSERT INTO assistant_requests(user_id,created_at,question,status,refuse_reason,model,effort,iterations,
              input_tokens,output_tokens,cache_read_tokens,cache_write_tokens,latency_ms,error_code)
            VALUES(:user,:at,:question,:status,:reason,:model,:effort,:iterations,:in,:out,:cacheRead,:cacheWrite,:latency,:error)
            """, map("user", record.userId(), "at", LocalDateTime.now(clock), "question", record.question(),
                "status", record.status(), "reason", record.refuseReason(), "model", record.model(),
                "effort", record.effort(), "iterations", record.iterations(), "in", record.inputTokens(),
                "out", record.outputTokens(), "cacheRead", record.cacheReadTokens(), "cacheWrite", record.cacheWriteTokens(),
                "latency", record.latencyMs(), "error", record.errorCode()));
        int seq = 0;
        for (ToolRun run : toolRuns) {
            db.update("""
                INSERT INTO assistant_tool_calls(request_id,seq,tool_name,input_json,allowed,result_rows,latency_ms,error_code)
                VALUES(:request,:seq,:tool,:input,:allowed,:rows,:latency,:error)
                """, map("request", id, "seq", ++seq, "tool", run.tool(), "input", run.inputJson(),
                    "allowed", run.allowed() ? 1 : 0, "rows", run.rows(), "latency", run.latencyMs(),
                    "error", run.errorCode()));
        }
        return id;
    }

    /** 본인 요청이고 아직 표시하지 않은 경우에만 남긴다. 조건을 UPDATE 한 문장에 넣어 동시에 두 번 눌러도 한 번만 성공한다. */
    @Transactional
    public boolean markWrong(long requestId, long userId, FeedbackReason reason) {
        return db.update("""
            UPDATE assistant_requests SET feedback_reason=:reason, feedback_at=:at
            WHERE id=:id AND user_id=:user AND feedback_reason IS NULL
            """, map("reason", reason.name(), "at", LocalDateTime.now(clock), "id", requestId, "user", userId)) == 1;
    }

    @Transactional(readOnly = true)
    public boolean existsFor(long requestId, long userId) {
        return db.count("SELECT COUNT(*) FROM assistant_requests WHERE id=:id AND user_id=:user",
                map("id", requestId, "user", userId)) > 0;
    }
}
