-- AI 비서 "답이 틀렸어요" 표시. 고른 이유 코드와 시각만 남기고, 답 원문·자유 입력은 저장하지 않는다(결정 D8).
-- 한 요청에 한 번만 표시할 수 있으므로 별도 테이블 없이 요청 행에 칸을 더한다.
ALTER TABLE assistant_requests
 -- WRONG_NUMBER / WRONG_PERSON / SHOULD_REFUSE / OTHER. NULL이면 표시하지 않은 것.
 ADD COLUMN feedback_reason VARCHAR(20) NULL,
 ADD COLUMN feedback_at DATETIME(6) NULL;
SELECT CONCAT('V9: assistant_feedback_marked=',COUNT(feedback_reason)) AS migration_summary FROM assistant_requests;
