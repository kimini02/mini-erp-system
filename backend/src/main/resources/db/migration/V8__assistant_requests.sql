-- AI 비서(읽기 전용 조회 채팅) 기록. 질문·도구 호출·토큰·지연·결과만 남기고, 답 원문은 저장하지 않는다(결정 D8).
-- user_id는 일부러 외래 키를 걸지 않는다: 사원 삭제·시연 공간 정리가 기록 때문에 막히지 않게 하려는 것이다.
CREATE TABLE assistant_requests (
 id BIGINT NOT NULL AUTO_INCREMENT,
 user_id BIGINT NOT NULL,
 created_at DATETIME(6) NOT NULL,
 question VARCHAR(1000) NOT NULL,
 -- ANSWER / REFUSE / CLARIFY: 모델이 낸 구조화 답. FAILED: 반복·시간 한도, 길이 초과, 모델 거절, 형식 오류, 상위 오류.
 -- 하루 질문 수·동시 처리 한도로 받지 않은 요청(429)은 저장하지 않는다: 한도 밖 요청이 DB 쓰기를 늘리지 않게 하려는 것이다.
 status VARCHAR(20) NOT NULL,
 refuse_reason VARCHAR(20) NULL,
 model VARCHAR(60) NOT NULL,
 effort VARCHAR(10) NOT NULL,
 iterations INT NOT NULL DEFAULT 0,
 input_tokens BIGINT NOT NULL DEFAULT 0,
 output_tokens BIGINT NOT NULL DEFAULT 0,
 cache_read_tokens BIGINT NOT NULL DEFAULT 0,
 cache_write_tokens BIGINT NOT NULL DEFAULT 0,
 latency_ms INT NOT NULL DEFAULT 0,
 -- 정상 종료가 아닐 때만: ITERATION_LIMIT, TIMEOUT(질문 전체 시간 초과), MAX_TOKENS, MODEL_REFUSAL, BAD_OUTPUT,
 -- UPSTREAM_RATE_LIMITED(429), UPSTREAM_OVERLOADED(529), UPSTREAM_SERVER_ERROR(5xx), UPSTREAM_TIMEOUT(호출 시간 초과), UPSTREAM_CONNECTION, UPSTREAM_REQUEST_ERROR(키 없음·잘못된 요청), UPSTREAM_ERROR(그 밖)
 error_code VARCHAR(40) NULL,
 PRIMARY KEY(id),
 INDEX idx_assistant_requests_user_created(user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE assistant_tool_calls (
 id BIGINT NOT NULL AUTO_INCREMENT,
 request_id BIGINT NOT NULL,
 seq INT NOT NULL,
 tool_name VARCHAR(60) NOT NULL,
 -- 모델이 넣은 입력(사용자 ID 칸은 도구 정의에 없다). 길면 잘라 저장한다.
 input_json VARCHAR(2000) NOT NULL,
 -- 권한 검사를 통과했는가(없는 도구·권한 없음이면 0). 입력 오류·실행 오류는 권한은 통과했으므로 1이다.
 allowed TINYINT(1) NOT NULL,
 result_rows INT NULL,
 latency_ms INT NOT NULL DEFAULT 0,
 -- 거절·실패 이유: PERMISSION_DENIED, UNKNOWN_TOOL, INVALID_INPUT, TOOL_LIMIT, EXECUTION_ERROR
 error_code VARCHAR(40) NULL,
 PRIMARY KEY(id),
 INDEX idx_assistant_tool_calls_request(request_id, seq),
 CONSTRAINT fk_assistant_tool_calls_request FOREIGN KEY(request_id) REFERENCES assistant_requests(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
SELECT CONCAT('V8: assistant_tables_ready=',COUNT(*)) AS migration_summary FROM assistant_requests;
