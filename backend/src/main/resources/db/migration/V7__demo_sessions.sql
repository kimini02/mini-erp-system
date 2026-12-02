-- 로그인 화면 "시연 해보기": 방문자마다 만드는 임시 시연 공간. 기존 V1~V6은 보존한다.
-- 시연 공간의 사용자·부서·프로젝트는 demo_session_id로 묶여, 만료 뒤 정리 배치가 한 번에 찾아 지운다.
-- 운영 데이터는 이 칸이 NULL이다.
CREATE TABLE demo_sessions (
 id BIGINT NOT NULL AUTO_INCREMENT,
 created_at DATETIME(6) NOT NULL,
 expires_at DATETIME(6) NOT NULL,
 -- 시연 끝내기를 눌렀을 때만 채운다. 값이 있으면 만료와 같게 본다.
 ended_at DATETIME(6) NULL,
 -- 실제 IP는 저장하지 않고 HMAC 해시만 둔다.
 client_ip_hash CHAR(64) NOT NULL,
 write_count INT NOT NULL DEFAULT 0,
 -- 정리 배치가 만료된 공간을 찾는다.
 PRIMARY KEY(id),
 INDEX idx_demo_sessions_expires(expires_at),
 INDEX idx_demo_sessions_ended(ended_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE users ADD demo_session_id BIGINT NULL,
 -- 시연 공간의 사용자 조회와 정리에 사용한다.
 ADD INDEX idx_users_demo_session(demo_session_id),
 ADD CONSTRAINT fk_users_demo_session FOREIGN KEY(demo_session_id) REFERENCES demo_sessions(id);
ALTER TABLE departments ADD demo_session_id BIGINT NULL,
 -- 시연 공간의 부서 조회와 정리에 사용한다.
 ADD INDEX idx_departments_demo_session(demo_session_id),
 ADD CONSTRAINT fk_departments_demo_session FOREIGN KEY(demo_session_id) REFERENCES demo_sessions(id);
ALTER TABLE projects ADD demo_session_id BIGINT NULL,
 -- 시연 공간의 프로젝트 조회와 정리에 사용한다.
 ADD INDEX idx_projects_demo_session(demo_session_id),
 ADD CONSTRAINT fk_projects_demo_session FOREIGN KEY(demo_session_id) REFERENCES demo_sessions(id);
SELECT CONCAT('M7: demo_sessions_ready=',COUNT(*)) AS migration_summary FROM demo_sessions;
