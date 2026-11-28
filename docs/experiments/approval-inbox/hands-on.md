# 결재함 배지 직접 확인하기

5년치 합성 데이터를 내 컴퓨터의 MariaDB에 남겨 두고, 변경 전 배지 쿼리의 실행 계획을 직접 확인하는 순서입니다. 배경과 측정 결과는 [배지 원인과 대안 비교](../../troubleshooting/M6-03-approval-inbox-badge-depth.md)에 있습니다.

- **내 컴퓨터에서만 씁니다.** 운영 서버나 개발 DB에는 이 데이터와 인덱스를 넣지 않습니다.
- 컨테이너의 root 계정은 비밀번호가 없고 포트는 `127.0.0.1`에만 엽니다. 합성 데이터만 담는 일회용입니다. 다 쓰면 6번으로 지웁니다.
- 필요한 것: 실행 중인 Docker, Java 17, 이 저장소. `33307` 포트가 비어 있어야 합니다.
- 1·2번은 같은 터미널에서 이어서 칩니다(`dump` 변수를 씁니다).

**걸린 시간**: 2026-11-28에 Apple M1에서 1번의 데이터 준비 약 35초, 컨테이너 생성·적재·통계 수집 5~7초, 3·4번의 SQL은 블록마다 1초 미만이었습니다. 문서의 명령 블록을 스크립트로 순서대로 실행해 잰 값입니다. Docker 이미지와 Maven 의존성은 이미 내려받아져 있었고, 읽으며 직접 치는 시간은 재지 않았습니다.

## 1. 데이터 준비

저장소 루트에서 실행합니다. `JAVA_HOME`은 자기 Java 17 경로로 바꿉니다. 측정 도구와 같은 코드(시드 42, 사원 301명, 한국 기준 2026-11-22 09:00)로 5년 데이터를 Testcontainers에 만들고 SQL 파일로 내보냅니다.

```bash
export JAVA_HOME=/Users/kimmini/Library/Java/JavaVirtualMachines/ms-17.0.16/Contents/Home
revision=$(git rev-parse HEAD)
copy=$(mktemp -d)
git archive "$revision" | tar -x -C "$copy"
(cd "$copy/backend" && ./mvnw -q -B -Duser.timezone=UTC -Dtest=ApprovalInboxExperiment -Dinbox.experiment=true -Dinbox.revision="$revision" -Dinbox.years=5 -Dinbox.dumpOnly=true test)
dump=$(ls "$copy"/backend/target/experiments/approval-inbox/*/5y/inbox.sql)
echo "$dump"
```

실험과 같은 이미지·설정으로 컨테이너를 만들고 적재합니다.

```bash
docker run -d --name inbox-handson -p 127.0.0.1:33307:3306 -e MARIADB_ALLOW_EMPTY_ROOT_PASSWORD=1 -v inbox-handson-data:/var/lib/mysql mariadb:10.11 --innodb-buffer-pool-size=512M --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci
until docker exec inbox-handson healthcheck.sh --connect --innodb_initialized >/dev/null 2>&1; do sleep 1; done
docker exec -i inbox-handson mariadb < "$dump"
docker exec inbox-handson mariadb inbox_experiment -e "ANALYZE TABLE approval_documents,approval_lines,approval_forms,users,positions,departments"
docker image inspect mariadb:10.11 --format '{{.Id}}'
```

마지막 줄이 `sha256:7db29378d4fd`로 시작하면 측정에 쓴 이미지와 같습니다. 다르면 읽기 수와 계획이 다를 수 있습니다.

## 2. 접속

```bash
docker exec -it inbox-handson mariadb inbox_experiment
```

적재를 확인합니다. 문서 32,592 · 결재선 68,556 · 사원 301이 나와야 합니다.

```sql
SELECT (SELECT COUNT(*) FROM approval_documents) AS documents,
       (SELECT COUNT(*) FROM approval_lines) AS line_count,
       (SELECT COUNT(*) FROM users) AS users;
```

5년 대표의 id는 `1`, 첫 팀 팀장은 `2`, 일반 사원은 `4`입니다. 아래 SQL은 대표로 바꿔 두었습니다. 다른 사람은 `=1`을 바꿉니다.

## 3. 변경 전 배지 SQL

e799f38의 `InboxRepository.counts()`가 실행하던 SQL입니다. 줄만 나눴고 `:actor`를 `1`로 바꿨습니다.

값과 읽기 수를 봅니다. `FLUSH STATUS`는 이 접속의 카운터를 0으로 만듭니다.

```sql
FLUSH STATUS;

SELECT
  (SELECT COUNT(*) FROM approval_documents d WHERE d.status='IN_PROGRESS'
    AND EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.status='PENDING' AND l.document_id=d.id AND l.line_kind='APPROVER')) AS `todo`,
  (SELECT COUNT(*) FROM approval_documents d WHERE d.status='IN_PROGRESS'
    AND EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.status='APPROVED' AND l.document_id=d.id AND l.line_kind='APPROVER')) AS `in-progress`,
  (SELECT COUNT(*) FROM approval_documents d WHERE d.status IN ('APPROVED','REJECTED')
    AND EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.document_id=d.id AND l.line_kind='APPROVER')) AS `done`,
  (SELECT COUNT(*) FROM approval_documents d WHERE d.drafter_id=1 AND d.status<>'DRAFT') AS `mine`,
  (SELECT COUNT(*) FROM approval_documents d WHERE d.drafter_id=1 AND d.status='DRAFT') AS `drafts`,
  (SELECT COUNT(*) FROM approval_documents d WHERE EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.document_id=d.id AND l.line_kind='REFERENCE')) AS `reference`;

SELECT SUM(VARIABLE_VALUE) AS handler_reads
FROM information_schema.SESSION_STATUS WHERE VARIABLE_NAME LIKE 'Handler_read%';
```

기대값: `93 / 0 / 21435 / 30 / 0 / 0`, 읽기 368,346.

옵티마이저의 예상 계획(실행하지 않음):

```sql
EXPLAIN FORMAT=JSON
SELECT
  (SELECT COUNT(*) FROM approval_documents d WHERE d.status='IN_PROGRESS'
    AND EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.status='PENDING' AND l.document_id=d.id AND l.line_kind='APPROVER')) AS `todo`,
  (SELECT COUNT(*) FROM approval_documents d WHERE d.status='IN_PROGRESS'
    AND EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.status='APPROVED' AND l.document_id=d.id AND l.line_kind='APPROVER')) AS `in-progress`,
  (SELECT COUNT(*) FROM approval_documents d WHERE d.status IN ('APPROVED','REJECTED')
    AND EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.document_id=d.id AND l.line_kind='APPROVER')) AS `done`,
  (SELECT COUNT(*) FROM approval_documents d WHERE d.drafter_id=1 AND d.status<>'DRAFT') AS `mine`,
  (SELECT COUNT(*) FROM approval_documents d WHERE d.drafter_id=1 AND d.status='DRAFT') AS `drafts`,
  (SELECT COUNT(*) FROM approval_documents d WHERE EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.document_id=d.id AND l.line_kind='REFERENCE')) AS `reference`\G
```

실제로 실행해 잰 값이 붙은 계획:

```sql
ANALYZE FORMAT=JSON
SELECT
  (SELECT COUNT(*) FROM approval_documents d WHERE d.status='IN_PROGRESS'
    AND EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.status='PENDING' AND l.document_id=d.id AND l.line_kind='APPROVER')) AS `todo`,
  (SELECT COUNT(*) FROM approval_documents d WHERE d.status='IN_PROGRESS'
    AND EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.status='APPROVED' AND l.document_id=d.id AND l.line_kind='APPROVER')) AS `in-progress`,
  (SELECT COUNT(*) FROM approval_documents d WHERE d.status IN ('APPROVED','REJECTED')
    AND EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.document_id=d.id AND l.line_kind='APPROVER')) AS `done`,
  (SELECT COUNT(*) FROM approval_documents d WHERE d.drafter_id=1 AND d.status<>'DRAFT') AS `mine`,
  (SELECT COUNT(*) FROM approval_documents d WHERE d.drafter_id=1 AND d.status='DRAFT') AS `drafts`,
  (SELECT COUNT(*) FROM approval_documents d WHERE EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.document_id=d.id AND l.line_kind='REFERENCE')) AS `reference`\G
```

### 함 하나씩 보기

여섯 서브쿼리를 하나씩 실행하면 어느 함이 비용을 만드는지 보입니다. 아래는 참조 함입니다. 대표는 참조받은 문서가 0건입니다.

```sql
FLUSH STATUS;

SELECT COUNT(*) AS reference_count FROM approval_documents d
WHERE EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.document_id=d.id AND l.line_kind='REFERENCE');

SELECT SUM(VARIABLE_VALUE) AS handler_reads
FROM information_schema.SESSION_STATUS WHERE VARIABLE_NAME LIKE 'Handler_read%';

ANALYZE FORMAT=JSON
SELECT COUNT(*) AS reference_count FROM approval_documents d
WHERE EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.document_id=d.id AND l.line_kind='REFERENCE')\G
```

다른 함은 3번 SQL에서 해당 괄호 안의 `SELECT`만 떼어 실행합니다. 5년 데이터의 함별 읽기 수는 다음과 같고, 합은 전체 배지의 읽기 수와 같습니다.

| 함 | 대표 결과 | 대표 읽기 | 팀장 결과 | 팀장 읽기 |
| --- | ---: | ---: | ---: | ---: |
| 대기 | 93 | 326 | 19 | 281 |
| 진행 | 0 | 101,394 | 11 | 9,065 |
| 완료 | 21,435 | 132,851 | 3,103 | 9,623 |
| 내 기안 | 30 | 32 | 110 | 112 |
| 임시 보관 | 0 | 1 | 0 | 1 |
| 참조 | 0 | 133,742 | 0 | 3,209 |
| 합 | | 368,346 | | 22,291 |

## 4. 후보 인덱스와 재작성

후보 인덱스를 추가합니다. 추가한 뒤에는 통계를 다시 모으고 3번의 세 블록을 다시 칩니다.

```sql
ALTER TABLE approval_lines ADD INDEX x_approval_lines_badge(approver_id,line_kind,status,document_id);
ANALYZE TABLE approval_lines, approval_documents;
```

문서 쪽 후보까지 더해 봅니다.

```sql
ALTER TABLE approval_documents ADD INDEX x_documents_status(status,id);
ANALYZE TABLE approval_lines, approval_documents;
```

두 인덱스를 지웁니다.

```sql
ALTER TABLE approval_documents DROP INDEX x_documents_status;
ALTER TABLE approval_lines DROP INDEX x_approval_lines_badge;
ANALYZE TABLE approval_lines, approval_documents;
```

인덱스 없이 쿼리를 재작성한 안입니다. 결과 6개가 같은지, 읽기 수가 얼마인지 봅니다. `EXPLAIN`·`ANALYZE`는 맨 앞에 붙입니다.

```sql
FLUSH STATUS;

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
      WHERE l.approver_id=1) AS from_lines
CROSS JOIN (SELECT COALESCE(SUM(m.status<>'DRAFT'),0) AS mine,
        COALESCE(SUM(m.status='DRAFT'),0) AS drafts
      FROM approval_documents m WHERE m.drafter_id=1) AS own;

SELECT SUM(VARIABLE_VALUE) AS handler_reads
FROM information_schema.SESSION_STATUS WHERE VARIABLE_NAME LIKE 'Handler_read%';
```

현재 채택안(대기함만)입니다.

```sql
FLUSH STATUS;

SELECT COUNT(*) AS todo FROM approval_documents d WHERE d.status='IN_PROGRESS'
  AND EXISTS (SELECT 1 FROM approval_lines l WHERE l.approver_id=1 AND l.status='PENDING'
              AND l.document_id=d.id AND l.line_kind='APPROVER');

SELECT SUM(VARIABLE_VALUE) AS handler_reads
FROM information_schema.SESSION_STATUS WHERE VARIABLE_NAME LIKE 'Handler_read%';
```

5년 데이터의 읽기 수 기대값입니다.

| 인덱스 | 쿼리 | 대표 | 팀장 |
| --- | --- | ---: | ---: |
| 없음 | 변경 전 6개 | 368,346 | 22,291 |
| 없음 | 재작성 | 90,610 | 6,530 |
| 결재선 | 변경 전 6개 | 140,540 | 19,084 |
| 결재선 | 재작성 | 45,490 | 6,530 |
| 결재선 + 문서 | 변경 전 6개 | 87,254 | 13,832 |
| 결재선 + 문서 | 재작성 | 45,490 | 6,530 |
| 없음 | 대기함만(채택안) | 326 | 281 |

- '결재선 + 문서' 인덱스의 재작성은 실습 컨테이너에서만 확인했고 비교 측정에는 없는 조합입니다.
- **인덱스를 추가·삭제한 직후의 첫 실행은 수십 회 크게 나올 수 있습니다**(확인한 예: 재작성이 90,632 또는 90,660으로 나온 뒤 90,610). 같은 블록을 한 번 더 실행해 비교합니다.
- 통계는 표본이므로 환경에 따라 계획이 바뀌면 값도 달라질 수 있습니다.

## 5. 결과에서 볼 곳

`subqueries` 배열의 항목 하나가 함 하나입니다. 어느 함인지는 `attached_condition`의 `status`·`line_kind` 조건으로 확인합니다(확인한 출력에서는 `SELECT`에 쓴 순서의 역순이었습니다: 참조, 임시 보관, 내 기안, 완료, 진행, 대기). `nested_loop` 안에서 먼저 나오는 테이블이 바깥 루프입니다.

| 키 | 뜻 | 여기서 볼 것 |
| --- | --- | --- |
| `table_name` | 읽는 테이블. `<subqueryN>`은 `EXISTS` 결과를 임시 테이블로 만든 것 | `d`와 `l` 중 무엇을 먼저 읽는가 |
| `access_type` | `ALL` 테이블 전체, `index` 인덱스 전체, `range` 범위, `ref` 인덱스 조회, `eq_ref` 키 1건 조회 | `l`이 `ALL`인지 `ref`인지, `d`가 `index`(전체)인지 |
| `possible_keys` / `key` / `used_key_parts` | 후보 인덱스 / 고른 인덱스 / 실제로 쓴 열 | 후보에 있는데 고르지 않은 인덱스, `line_kind`가 쓰였는지 |
| `rows` / `r_rows` | 예상 / 실제 행 수(루프 1회당). `r_`는 `ANALYZE`에만 있음 | 예상이 실제와 얼마나 다른가 |
| `r_loops` | 이 접근을 반복한 횟수 | 대략의 총 읽기는 `r_rows × r_loops` |
| `filtered` / `r_filtered` | 조건을 통과하는 예상 / 실제 비율(%) | 참조 함의 `l`: 예상 50, 실제 0 |
| `using_index` | 인덱스만 읽고 행을 읽지 않음 | 후보 인덱스를 추가한 뒤 생기는가 |
| `materialized` | `EXISTS`를 임시 테이블로 만드는 세미조인 방식 | 바깥이 `d`면 임시 테이블을 조회만 하고, `<subqueryN>`이 먼저면 임시 테이블에서 출발 |
| `first_match` | 맞는 줄을 하나 찾으면 멈추는 세미조인 방식 | 문서 인덱스를 추가했을 때 나타나는가 |

## 6. 정리

`exit`로 접속을 끝낸 뒤 컨테이너와 볼륨을 지웁니다. `copy`는 1번에서 만든 임시 폴더입니다.

```bash
docker rm -f inbox-handson
docker volume rm inbox-handson-data
rm -rf "${copy:?}"
```

잠시 멈췄다가 이어서 쓰려면 `docker stop inbox-handson`, `docker start inbox-handson`을 씁니다.
