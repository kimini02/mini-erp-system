# M2-4 결재 동시성 실험

[M2-4 기록](../../troubleshooting/M2-4-document-concurrency.md)의 선택(사용자 행 잠금, 조건부 갱신, version, `READ_COMMITTED`)이 각각 무엇을 막는지 대안을 바꿔 가며 확인하고, 트랜잭션의 시간축을 남기는 실험입니다. 결과와 해석은 [동시성 심화 기록](../../troubleshooting/M2-4-concurrency-depth.md)에 있습니다.

**운영 코드는 바꾸지 않습니다.** 변형은 외부 사본에 패치로만 적용합니다.

## 재현

실험 코드 커밋: `b9d00e91d825acf1d7077ee964a02d4bfcfb0c48`. Docker와 Java 17이 필요합니다. 저장소 루트에서 실행합니다.

```bash
export JAVA_HOME=/Users/kimmini/Library/Java/JavaVirtualMachines/ms-17.0.16/Contents/Home
REV=b9d00e91d825acf1d7077ee964a02d4bfcfb0c48
run() { # run <변형> <실험 클래스>
  copy=$(mktemp -d)
  git archive "$REV" | tar -x -C "$copy"
  if [ "$1" != V1 ]; then (cd "$copy" && git apply "docs/experiments/m2-4-concurrency/variants/$1.patch"); fi
  (cd "$copy/backend" && ./mvnw -q -B -Duser.timezone=UTC -Dtest="$2" -Dconcurrency.experiment=true \
     -Dconcurrency.variant="$1" -Dconcurrency.revision="$REV" test)
  echo "$copy/backend/target/experiments/concurrency"
}
for v in V1 V2 V3 V4 V2b V3b; do run $v DocumentConcurrencyExperiment; done
run V1 LegacyRaceTimelineExperiment
run V1 DeadlockExperiment
run R1 DeadlockExperiment
run V1 LockTimeoutExperiment

# 외래 키 인덱스 실험(심화 기록 7절). 같은 run 함수에 커밋만 바꾼다.
REV=d36edcb2ac2d30c0e9556b8eca45a1e124a74a24
run V1 ForeignKeyIndexProbe
run F1 ForeignKeyIndexProbe
run V1 DeadlockExperiment
run F1 DeadlockExperiment
run F1 DocumentConcurrencyExperiment
```

F1의 쓰기 비용은 M6-03의 결재함 실험 도구로 쟀습니다. 이 도구는 이 브랜치에 없고 커밋 `365da17`(브랜치 `perf/approval-inbox-adopt-claude`)에 있으며, 설명은 그 커밋의 `docs/experiments/approval-inbox/README.md`에 있습니다. 적재 뒤 `inbox.ddl`로 F1 DDL을 적용하고 대량 쓰기만 비교합니다. 기준(빈 `inbox.ddl`)과 F1을 1년·5년에서 각각 2회 실행했습니다.

```bash
REV=$(git rev-parse 365da17)
F1DDL="ALTER TABLE approval_lines ADD INDEX idx_approval_lines_approver(approver_id);ALTER TABLE approval_lines DROP INDEX idx_approval_lines_turn;ALTER TABLE approval_lines ADD INDEX idx_approval_lines_turn(approver_id,status,document_id)"
copy=$(mktemp -d); git archive "$REV" | tar -x -C "$copy"
(cd "$copy/backend" && ./mvnw -q -B -Duser.timezone=UTC -Dtest=ApprovalInboxExperiment -Dinbox.experiment=true \
   -Dinbox.revision="$REV" -Dinbox.years=1 -Dinbox.warmups=1 -Dinbox.samples=3 -Dinbox.stabilityRuns=1 \
   -Dinbox.writeSamples=15 -Dinbox.badge=current -Dinbox.bulkWrites=true "-Dinbox.ddl=$F1DDL" test)
# 기준은 "-Dinbox.ddl=" 로, 5년은 -Dinbox.years=5 로 바꾼다.
```

| 속성 | 기본값 | 의미 |
| --- | --- | --- |
| `concurrency.experiment` | 없음 | `true`일 때만 실험 클래스가 실행됩니다. 클래스 이름이 Surefire 기본 패턴이 아니라 전체 테스트에도 포함되지 않습니다. |
| `concurrency.variant` | 필수 | 적용한 패치의 이름. 실행한 SQL과 격리 수준이 선언과 다르면 실패합니다(교착 실험은 승인의 첫 행 잠금으로 확인). `d36edcb`부터는 `approver_id` 외래 키가 쓰는 인덱스도 확인합니다(F1은 `idx_approval_lines_approver`, 나머지는 `idx_approval_lines_turn`). |
| `concurrency.revision` | 필수 | 40자리 커밋 해시 |
| `concurrency.trials` | `10` | 시나리오·방식별 반복 횟수 |
| `concurrency.timeoutTrials` | `3` | 대기 초과 사례별 반복 횟수 |

실험은 요청의 성공·실패를 판정하지 않고 기록합니다. 테스트 통과는 "끝까지 실행됐고 변형이 맞게 적용됐다"는 뜻이며, 결과는 `trials.json`의 `violations`를 봅니다.

## 변형

| 변형 | 패치 | 내용 |
| --- | --- | --- |
| V1 | 없음 | 현재 코드: 사용자 행 잠금 + 문서 행 잠금 + 조건부 갱신 + version + `READ_COMMITTED` |
| V2 | [V2.patch](variants/V2.patch) | 사용자 행 잠금 제거 |
| V3 | [V3.patch](variants/V3.patch) | 사용자 행 잠금 제거 + 결재 줄의 `status='PENDING'` 조건 제거 |
| V4 | [V4.patch](variants/V4.patch) | `DocumentService`의 격리 수준만 `REPEATABLE_READ` |
| V2b | [V2b.patch](variants/V2b.patch) | 사용자 행·문서 행 잠금 제거 (조건부 갱신 + version) |
| V3b | [V3b.patch](variants/V3b.patch) | 두 행 잠금 + `PENDING` 조건 제거 (version만) |
| R1 | [R1.patch](variants/R1.patch) | 승인만 문서 행 → 사용자 행 순서 (교착 실험용) |
| F1 | [F1.patch](variants/F1.patch) | 코드는 V1. 실험용 마이그레이션 `V7__exp_f1_approver_fk_index.sql`을 더해 `approval_lines.approver_id` 외래 키가 `(approver_id)` 단독 인덱스를 쓰게 함 |

V2~R1 패치는 `33c51b0`의 `DocumentService`·`DocumentStore` 기준입니다. 해당 파일이 바뀌면 적용되지 않을 수 있습니다. F1 패치는 새 파일만 더하므로 마이그레이션이 V6까지인 커밋에 적용됩니다.

## 측정 방법

- 임의 포트로 서버를 띄우고 `java.net.http.HttpClient`로 실제 HTTP 요청을 보냅니다. 요청 스레드가 장벽에 모인 뒤 동시에 출발합니다. 장벽이 풀린 순간이 `t_ms = 0`입니다.
- 테스트 전용 DataSource 프록시와 서블릿 필터(`Timeline`)가 요청 표시가 있는 스레드의 문장 실행, 읽은 `status`·`available`·`last_seq`·`count(*)` 값, 영향 행 수, 커밋·롤백, DB 오류 번호, 응답 상태를 남깁니다.
- `ForeignKeyIndexProbe`(F1 실험용)는 요청을 보내지 않고 JDBC로 직접 확인합니다. ① 없는 사용자를 결재자로 넣어 실패시킨 뒤 `SHOW ENGINE INNODB STATUS`의 `LATEST FOREIGN KEY ERROR`에서 외래 키가 쓰는 인덱스 이름을 읽고, ② 다른 연결이 사용자 행을 `FOR UPDATE`로 잡은 동안 문장별로 기다리는지(대기 제한 2초, 500ms 뒤 `TRANSACTIONS` 절의 대기 잠금)를 보고, ③ 외래 키 확인을 끄고 만든 고아 결재 줄의 상태만 바꿔 외래 키 확인이 도는지 보고, ④ V1에서는 DDL 단계마다 외래 키 인덱스를 다시 읽습니다. 모든 쓰기는 롤백합니다.
- 기존 `JdbcProbe`는 확장하지 않았습니다. 그 관찰 장치는 테스트 스레드에 거는 방식이라 서버 요청 스레드와 커밋·롤백을 볼 수 없고, 리팩토링 안전망 기록에도 쓰이고 있습니다.
- 시각은 문장이 **반환한** 시점이고 `duration_ms`는 실행에 걸린 시간입니다. 잠금 대기만 따로 잰 값이 아닙니다.
- MariaDB 10.11.19 Testcontainer(`sha256:7db29378…`), JVM Microsoft 17.0.16, UTC. `tx_isolation=REPEATABLE-READ`(앱이 트랜잭션마다 지정), `innodb_snapshot_isolation=OFF`, `innodb_deadlock_detect=ON`, `innodb_rollback_on_timeout=OFF`, `innodb_lock_wait_timeout=50`(대기 초과 실험만 3).
- 문서·결재자 구성은 실험이 준비합니다(결재 단계는 부서장 1단계로 바꾸고, 일반 품의만 직접 지정 허용). 서버 시계는 테스트 고정 시각입니다.

## 원본

`~/workflow-smoke/concurrency-depth/<실행 ID>/`: `meta.json`(DB 설정), `trials.json`(시행별 요청 결과·정합성), `events.csv`(전체 시간축), 교착 실험은 `deadlocks.txt`(`SHOW ENGINE INNODB STATUS`의 최근 교착, 시나리오·방식마다 첫 1건). 실행 로그는 `logs/`.

| 종류 | 변형 | 실행 ID(= 폴더 이름) |
| --- | --- | --- |
| matrix | V1 | `20261129T051119Z-matrix-V1-7d68d93` |
| legacy | LEGACY | `20261129T051142Z-legacy-LEGACY-7d68d93` |
| deadlock | V1 | `20261129T051200Z-deadlock-V1-7d68d93` |
| timeout | V1 | `20261129T051239Z-timeout-V1-7d68d93` |
| matrix | V2 | `20261129T051420Z-matrix-V2-7d68d93` |
| matrix | V3 | `20261129T051452Z-matrix-V3-7d68d93` |
| matrix | V4 | `20261129T051521Z-matrix-V4-7d68d93` |
| matrix | V2b | `20261129T051548Z-matrix-V2b-7d68d93` |
| matrix | V3b | `20261129T051614Z-matrix-V3b-7d68d93` |
| deadlock | R1 | `20261129T051640Z-deadlock-R1-7d68d93` |

2026-11-29에 순서대로 하나씩 실행했습니다.

외래 키 인덱스 실험(커밋 `d36edcb`)은 `~/workflow-smoke/concurrency-depth/fk-index/`에 있습니다. 탐침은 `trials.json`(구조·외래 키 오류·탐침별 결과)과 `fk-errors.txt`(외래 키 오류 기록 중 인덱스를 말하는 줄)를 남깁니다.

| 종류 | 변형 | 실행 ID(= 폴더 이름) |
| --- | --- | --- |
| fk-probe | V1 | `20261129T090033Z-fk-probe-V1-f205eaa` |
| fk-probe | F1 | `20261129T090109Z-fk-probe-F1-f205eaa` |
| deadlock | V1 (재측정) | `20261129T090139Z-deadlock-V1-f205eaa` |
| deadlock | F1 | `20261129T090220Z-deadlock-F1-f205eaa` |
| matrix | F1 | `20261129T090304Z-matrix-F1-f205eaa` |

쓰기 비용 원본은 `fk-index/write-cost/<base|f1|base5y|f15y>-<1|2>/<UTC시각>-8c52805a090a/`(`results.json`, `summary.md`), 실행 로그는 `fk-index/write-cost/logs/`입니다.

## 시간축 표본

열: `run_id, variant, scenario, trial, tx, step, t_ms, duration_ms, affected_rows, note`. 원본에서 업무 트랜잭션과 요청 시작·응답만 남겼습니다(인증 필터의 조회 트랜잭션 제외). 각 파일은 해당 실행의 1회분입니다.

| 파일 | 내용 |
| --- | --- |
| [timeline-legacy-s1.csv](timeline-legacy-s1.csv) | 옛 구조: 둘 다 읽은 뒤 조건 없이 갱신(읽기 뒤 장벽 포함) |
| [timeline-v1-s1.csv](timeline-v1-s1.csv) | V1 동시 승인 |
| [timeline-v1-s3a.csv](timeline-v1-s3a.csv) | V1 동시 상신: 잠금 뒤 잔여 0을 읽고 422 |
| [timeline-v4-s3a.csv](timeline-v4-s3a.csv) | V4 동시 상신: 커밋 뒤에도 잔여 2를 읽음 |
| [timeline-v4-s2.csv](timeline-v4-s2.csv) | V4 승인 대 회수: 조건부 갱신은 통과, version이 거절 |
| [timeline-v2-s3a.csv](timeline-v2-s3a.csv) | V2 동시 상신: 두 요청이 동시에 잔여를 읽음 |
| [timeline-v2b-s1.csv](timeline-v2b-s1.csv) | V2b 동시 승인: 조건부 갱신이 거절 |
| [timeline-v3b-s1.csv](timeline-v3b-s1.csv) | V3b 동시 승인: version이 거절 |
| [timeline-v1-cross-approve.csv](timeline-v1-cross-approve.csv) | V1 교차 승인 교착 |
| [timeline-v1-cross-submit.csv](timeline-v1-cross-submit.csv) | V1 교차 상신 교착 |
| [timeline-r1-deadlock.csv](timeline-r1-deadlock.csv) | R1 잠금 순서 위반 교착 |
| [timeline-f1-cross-approve.csv](timeline-f1-cross-approve.csv) | F1 교차 승인: 두 상태 갱신이 기다리지 않고 성공, 이력 INSERT에서 교착 |
| [timeline-v1-timeout-after-write.csv](timeline-v1-timeout-after-write.csv) | V1 대기 초과: 쓰기 1건 뒤 실패해 롤백 |
