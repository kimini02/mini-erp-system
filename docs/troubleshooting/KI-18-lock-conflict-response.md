# KI-18 — 잠금 충돌(교착·잠금 대기 초과) 응답

문제 출처: M2-4 동시성 심화 실험 중 발견. 실험 기록은 브랜치 `exp/m2-4-concurrency-depth`의 `docs/troubleshooting/M2-4-concurrency-depth.md` 4·5절에 있다.

## 증상

- 교착(MariaDB 1213)과 잠금 대기 초과(1205)가 `500 INTERNAL_SERVER_ERROR` "서버 내부 오류가 발생했습니다."로 나갔다. 실제 포트 실험에서 교차 승인·교차 상신 교착 40/40, 대기 초과 21/21이 모두 500이었다.
- 데이터는 안전했다. 실패한 요청의 변경은 남지 않았고 잠금이 풀린 뒤 같은 요청은 21/21 성공했다. 그런데 화면은 서버 고장처럼 보였다.
- 서버 로그에는 ERROR와 스택이 남아, 다시 하면 되는 충돌과 진짜 서버 오류가 섞였다.

## 원인

- catch-all `Exception` 처리기가 DB 예외를 모두 500으로 보냈다.
- 1205는 예외 종류로도 구분되지 않았다. Spring JDBC 6.2의 `JdbcTemplate`은 클래스패스 루트에 `sql-error-codes.xml`이 없으면 `SQLExceptionSubclassTranslator`를 쓴다(`JdbcAccessor.getExceptionTranslator()` 바이트코드로 확인). 이 변환기는 JDBC 예외 하위 클래스 → SQLState 순으로 분류하고 오류 번호 표를 보지 않는다.
  - 1213: MariaDB 드라이버가 `SQLTransactionRollbackException`(SQLState 40001)으로 던져 `CannotAcquireLockException`이 된다.
  - 1205: SQLState `HY000`의 일반 `SQLException`이라 어느 규칙에도 걸리지 않아 `UncategorizedSQLException`이 된다.
  - Spring 내장 오류 번호 표(`sql-error-codes.xml`의 MySQL·MariaDB 항목)에는 1205가 `cannotAcquireLockCodes`에 있지만, 기본 변환기는 이 표를 쓰지 않는다.
- 위 예외 사슬은 실험 원본에 남은 실제 값이다(1213 `CannotAcquireLockException ← SQLTransactionRollbackException`, 1205 `UncategorizedSQLException ← SQLException`).

## 검토한 방법

| 방법 | 바뀌는 범위 | 판단 |
| --- | --- | --- |
| 클래스패스 루트에 `sql-error-codes.xml`을 둔다 | 앱의 모든 `JdbcTemplate`이 오류 번호 기반 변환기로 바뀐다. 1205 말고도 다른 DB 오류의 예외 종류가 달라질 수 있어 영향을 다 셀 수 없다 | 쓰지 않음 |
| `JdbcTemplate`에 변환기를 직접 지정 | 위와 같은 범위에 빈 설정 코드가 더해진다 | 쓰지 않음 |
| 예외 처리기에서 원인의 MariaDB 오류 번호로 판단 | 응답 한 곳만 바뀐다. 다른 코드가 받는 예외 종류는 그대로다. JPA 경로도 원인 사슬에 `SQLException`이 있으면 같게 처리된다 | **선택** |
| 자동 재시도 | 사용자 결정(11/29)으로 두지 않는다 | - |

## 선택한 방법

- `GlobalExceptionHandler`에 `DataAccessException` 처리기를 더했다. 원인 사슬에 오류 번호 1213·1205인 `SQLException`이 있으면 `409 LOCK_CONFLICT` "다른 요청과 겹쳤습니다. 잠시 후 다시 시도해 주세요."로 답한다. 아니면 기존 catch-all(`handleException`)을 그대로 호출하므로 500 응답과 ERROR 로그가 전과 같다.
- 409로 바꾼 충돌마다 WARN 한 줄을 남긴다. 고정 문구, 오류 번호, 요청 메서드, 매핑 패턴만 있다. 예외·스택·SQL·사용자·문서 값은 남기지 않는다. 매핑 패턴이 없으면 실제 경로 대신 `unknown`을 쓴다.

  ```text
  Lock conflict answered with 409 mariadbError=1213 method=POST path=/api/v1/approval-documents/{id}/approve
  ```

- 롤백은 바꾸지 않았다. 교착은 InnoDB가 진 트랜잭션 전체를 되돌린다. 대기 초과는 `innodb_rollback_on_timeout=OFF`라 DB가 실패한 문장만 되돌리고, 예외가 서비스 밖으로 나갈 때 Spring이 트랜잭션을 롤백한다. 응답 처리기는 그 뒤에 실행된다.
- 자동 재시도는 넣지 않았다. 대신 위 WARN 줄로 운영 빈도를 세어 v2에서 판단한다.
- 오류 번호로 판별하는 방식, `LOCK_CONFLICT`, 안내 문구, WARN 내용은 2026-11-29 사용자가 확정했다.
- `DocumentService`의 `READ_COMMITTED`에 필요한 이유를 주석으로 남겼다(심화 기록 3절, S3a).

## 응답 비교

| 경우 | 수정 전 | 수정 후 |
| --- | --- | --- |
| 교착 1213 | 500 `INTERNAL_SERVER_ERROR`, ERROR 로그와 스택 | 409 `LOCK_CONFLICT`, WARN 한 줄 |
| 잠금 대기 초과 1205 | 500 `INTERNAL_SERVER_ERROR`, ERROR 로그와 스택 | 409 `LOCK_CONFLICT`, WARN 한 줄 |
| 그 밖의 DB 오류(외래 키 1452, 중복 1062, 기타 번호, 번호 없는 예외) | 500, ERROR 로그와 스택 | 같음(단위 테스트로 응답 본문·로그 문구 비교) |
| DB 오류가 아닌 예외 | 처리기 그대로 | 같음 |

## 화면

프런트는 바꾸지 않았다. 코드로만 확인했고 화면을 띄워 보지는 않았다.

- 승인·반려 모달(`ApprovalDocumentPage.jsx`의 `onActionError`): `DOCUMENT_STATE_CONFLICT`만 토스트와 새로고침으로 처리하고, 나머지는 서버 `message`를 모달 안 오류로 보여 준다. 모달과 입력한 의견이 남아 같은 버튼으로 다시 시도할 수 있다. 전에는 "서버 내부 오류가 발생했습니다."가 보였고 이제 안내 문구가 보인다.
- 상신(`ApprovalDraftPage.jsx`): 폼 오류로 서버 `message`를 보여 준다.
- 회수: 토스트로 서버 `message`를 보여 주고 문서를 다시 읽는다.
- 메시지는 `lib/errors.js`의 `getErrorMessage`가 응답의 `error.message`를 꺼낸다. 409에 대한 공통 가로채기(`api/axios.js`)는 없다.

## 빈도 세기

운영 앱 로그는 journald의 `workflow` 유닛에 있다(`deploy/README.md`의 운영 관찰 절). 아래 명령은 서버에서 실행해 보지 않았다.

```bash
sudo journalctl -u workflow --since today --no-pager | grep -c 'Lock conflict answered with 409'
```

```bash
sudo journalctl -u workflow --since today --no-pager | grep -o 'Lock conflict answered with 409 .*' | sort | uniq -c
```

```bash
sudo journalctl -u workflow --since "7 days ago" --no-pager -o short-iso | grep 'Lock conflict answered with 409' | cut -c1-10 | sort | uniq -c
```

두 번째는 오류 번호·경로별, 세 번째는 최근 7일의 날짜별 건수다. journald는 persistent·300M 한도라 오래된 줄은 지워질 수 있다.

## 검증

2026-11-29, Java 17.0.16, UTC JVM, MariaDB 10.11 Testcontainers. 요청은 MockMvc로 보냈다(서버 포트 없음). 의존성은 Spring Boot 3.5.13, spring-jdbc 6.2.17, mariadb-java-client 3.5.7이다(기록 실행의 classpath 기준).

**테스트가 확인하는 것**

| 테스트 | 확인 |
| --- | --- |
| `LockConflictDeadlockTest` | 교차 승인을 결정적으로 교착시킨다(테스트 연결이 두 문서 행을 잡고, 두 요청이 각자 기안자 행을 잡은 채 문서 행에서 기다리는 것을 `INNODB_LOCK_WAITS`로 확인한 뒤 놓는다). 응답 200 하나·409 하나, 409 본문의 코드·문구, 진 요청 문서의 문서·결재 줄·이력·알림 행이 처리 전과 같음, 이긴 문서 `APPROVED`, WARN 한 줄(1213), ERROR 0 |
| `LockConflictWaitTimeoutTest` | 이 테스트의 연결만 `innodb_lock_wait_timeout=1`. 2단계 문서의 1단계 승인 중 다음 결재자 행을 테스트 연결이 잡는다. 409, 대기 초과 전에 자기 결재 줄 갱신이 1행 실행됐고(`JdbcProbe`) 그 쓰기까지 처리 전과 같음, WARN 한 줄(1205), ERROR 0, 잠금이 풀린 뒤 같은 요청은 200 |
| `LockConflictHandlerTest` | 1213·1205 → 409와 WARN 두 줄(스택 없음). 매핑 패턴이 없으면 `path=unknown`. 그 밖의 DB 오류 4종(1452, 1062, 1105, 번호 없는 `QueryTimeoutException`) → 기존 catch-all과 같은 500 본문과 같은 ERROR 로그 문구 |

**수정 전 재현**: develop `a39f713` 외부 사본에 새 통합 테스트 2개만 얹어 3회 실행했다. 단위 테스트는 새 메서드를 불러 컴파일되지 않아 뺐다.

| 테스트 | 수정 전 (3회) | 수정 후 (3회 반복) |
| --- | --- | --- |
| `LockConflictDeadlockTest` | 3/3 실패: 응답 `[500, 200]` (기대 `[200, 409]`) | 3/3 통과. 진 쪽은 A의 문서 승인 1회, B의 문서 승인 2회 |
| `LockConflictWaitTimeoutTest` | 3/3 실패: 500 (기대 409) | 3/3 통과 |

**전체 UTC(기록 끔)**: 413개 통과, 실패·오류·건너뜀 0(develop 408 + 새 테스트 5).

**리팩토링 안전망**: 기준선 파일은 바꾸지 않았다. develop `a39f713` 외부 사본과 이 브랜치에서 각각 기록하고(둘 다 기록 모드 전체 통과: 408·413), develop 기록을 기준으로 이 브랜치 기록을 비교해 새로 생긴 차이만 골랐다.

| 비교 | 차이 | SQL 순서 경고 |
| --- | ---: | ---: |
| 기준선 ↔ develop 기록 | 531 | 10 |
| 기준선 ↔ 이 브랜치 기록 | 568 | 11 |
| **develop 기록 ↔ 이 브랜치 기록** | **37** | 9 |

- 새 차이 37건은 모두 새 테스트에서 나왔고 의도된 것이다. 새 테스트 프레임 28건(단위 12, 교착 8, 대기 초과 8)과 새 테스트만 쓰는 SQL 9건(문서 행 스냅샷 조회 4, 재시도 뒤 결재 줄 상태 확인 1, 테스트 연결의 문서 행 잠금 1, 잠금 대기 설정·확인 3)이다.
- 기존 테스트의 SQL·응답 차이는 0건이다.
- 순서 경고 9건은 기존 동시성 테스트(작업 스레드)의 SQL 순서이며 SQL 횟수는 모두 같았다. 두 기록 사이에서 실행마다 달라지는 순서로 보며, 비교기는 이를 차이로 세지 않는다.
- 교착 테스트의 대기 확인은 안전망이 호출 수에서 빼는 기존 진단 폴링문(`M4DeterministicLockTest`와 같은 `INNODB_LOCK_WAITS` 조회)을 쓴다. 폴링 횟수가 실행마다 달라도 차이가 생기지 않는다.

**이상값**: 처음 쓴 교착 테스트는 `INNODB_TRX`의 `trx_state='LOCK WAIT'` 수로 대기를 확인했다. develop 사본의 1회 실행에서 두 요청이 실제로 막혀 있었는데도(잠금을 놓은 직후 교착이 났다) 15초 동안 0으로 읽혀 사전 조건에서 실패했다. 원인은 찾지 못했다. 위의 방식(요청 연결 ID + `INNODB_LOCK_WAITS`)으로 바꾼 뒤 브랜치 3회·develop 3회 모두 사전 조건을 통과했다. 이 브랜치의 대상 실행 1회와 전체 실행 1회는 바꾸기 전 방식으로도 통과했다.

## 남은 것

- 교착 자체는 그대로다. 교차 승인·교차 상신은 여전히 한쪽이 실패한다. 줄이는 방법은 v2에서 정한다.
- 운영 DB의 잠금 대기 제한은 50초다(2026-11-29 사용자가 운영 서버에서 `@@innodb_lock_wait_timeout`을 읽어 확인, 읽기만). nginx `/api/`의 `proxy_read_timeout` 30초보다 길어서, 30초 넘게 기다린 요청은 409 대신 설정상 `error_page 502 503 504 =503 @api_unavailable`의 "서버를 점검하고 있습니다" 503을 받는다(설정 근거, 재현하지 않음). 순서 문제는 v2로 미뤘다.
- 그래서 1205 → 409 경로는 대기 순서를 맞추기(v2) 전에는 운영에서 사용자에게 닿지 않는다. 테스트처럼 대기 제한이 30초보다 짧을 때만 닿는다. 앱은 50초에 1205를 받아 WARN 한 줄을 남길 것으로 보지만, 그 409는 nginx가 이미 503을 보낸 뒤라 사용자에게 가지 않는다(추정). 운영 로그의 1205 건수는 "점검 중" 503을 본 요청 수에 가깝다고 읽어야 한다.
- 1213·1205 외의 잠금 관련 번호(예: `NOWAIT`의 3572)는 다루지 않았다. 현재 코드는 `NOWAIT`을 쓰지 않는다.
- WARN 줄에는 어느 문장에서 충돌했는지가 없다. 사용자 결정으로 더하지 않는다(경로 패턴으로 승인·상신을 구분할 수 있다).
