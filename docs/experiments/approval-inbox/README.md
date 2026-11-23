# 결재함 조회 실험

이 실험은 현재 결재함 구현의 개선 전 기준선을 남깁니다. 같은 합성 회사를 1·3·5년치로 만들고, 문서가 쌓일 때 조회 비용과 실행 계획이 어떻게 달라지는지 비교합니다.

- 기간마다 새 MariaDB 10.11 Testcontainer에 앱의 Flyway 마이그레이션을 적용합니다. 운영과 같은 512 MiB 버퍼 풀, `utf8mb4_unicode_ci`를 사용합니다.
- 기안자와 양식마다 실제 결재선 해석기를 한 번 호출한 뒤 스냅샷을 사용합니다. 대표는 활성 결재자가 없어 즉시 승인됩니다. 특근은 한 단계, 휴가와 품의는 두 단계이며 휴가에만 인사 참조가 붙습니다.
- 실제 `InboxRepository.search/counts`가 만든 SQL과 바인딩을 테스트용 `SqlStore`에서 받아 계측합니다. 호출 전체의 지연과 Handler 합계를 주 지표로 사용합니다. SQL별 기록은 실행 순번과 SQL SHA-256으로 식별합니다.
- 동일한 물리 연결에서 각 SQL 앞뒤의 세션 Handler 값을 비교합니다. 예열과 지연 측정은 이 진단 없이 수행하고, 수치 수집과 `ANALYZE FORMAT=JSON`은 별도 실행에서 수행합니다.
- 마지막에 실제 상신과 첫 단계·최종 승인을 서비스에서 실행합니다. 읽기 측정에 이 문서들을 섞지 않습니다.

## 실행

Java 17과 Docker를 켠 뒤 저장소의 `backend`에서 실행합니다. 실험 클래스 이름은 Surefire의 기본 패턴에 포함되지 않으며, 명시적으로 선택해도 속성을 켜야 실행됩니다.

```bash
./mvnw -Duser.timezone=UTC -Dtest=ApprovalInboxExperiment -Dinbox.experiment=true test
```

작업 트리 밖에서 실행하려면 저장소 루트에서 다음과 같이 현재 커밋을 풉니다. `JAVA_HOME`은 Java 17 설치 경로로 먼저 설정합니다.

```bash
revision=$(git rev-parse HEAD)
copy=$(mktemp -d)
git archive "$revision" | tar -x -C "$copy"
cd "$copy/backend"
./mvnw -Duser.timezone=UTC -Dtest=ApprovalInboxExperiment -Dinbox.experiment=true \
  -Dinbox.revision="$revision" test
```

소규모 확인은 같은 명령 끝의 `test` 앞에 다음 옵션을 추가합니다.

```text
-Dinbox.years=1 -Dinbox.teams=2 -Dinbox.teamSize=4 -Dinbox.warmups=1
-Dinbox.samples=3 -Dinbox.stabilityRuns=2 -Dinbox.writeSamples=3
```

| 속성 | 기본값 | 의미 |
| --- | --- | --- |
| `inbox.years` | `1,3,5` | 반복해서 볼 보관 기간, 년 단위 |
| `inbox.teams`, `inbox.teamSize` | `10`, `30` | 대표 외 팀 수와 팀장 포함 팀 인원. 첫 팀에서 인사 담당과 일반 사원을 골라 팀 크기는 최소 3명입니다. |
| `inbox.seed` | `42` | 기안 날짜·제목·상태를 결정하는 시드 |
| `inbox.reference` | `2026-11-22T09:00:00` | 한국 기준 시각 |
| `inbox.warmups`, `inbox.samples` | `3`, `15` | 각 조회 시나리오의 예열·수집 횟수 |
| `inbox.stabilityRuns` | `12` | 통계를 다시 수집하고 계획을 기록하는 횟수 |
| `inbox.writeSamples` | `15` | 기간별 실제 상신 → 첫 승인 → 최종 승인 흐름 횟수. 예열 흐름은 별도입니다. |

종료 시 `INBOX_EXPERIMENT_RESULTS`로 출력 경로를 표시합니다. Maven 실행 디렉터리 아래 `target/experiments/approval-inbox/<UTC시각>-<커밋>/`에서 `results.json`, `summary.md`, `1y/`·`3y/`·`5y/`의 MariaDB 분석 원본을 볼 수 있습니다. 실패한 실행의 디렉터리에는 일부 계획만 남을 수 있습니다.

## 데이터 가정

- 대표가 최상위 부서장입니다. 각 팀에 재직 중인 팀장 1명과 사원이 있습니다. 직급은 Flyway 시드 5개를 쓰며 사원 직급은 팀 안에서 고정 분포로 섞습니다. 첫 팀의 첫 일반 사원을 인사 담당으로 정합니다. 마이그레이션이 조건부로 설치하는 휴가 참조 단계는 실험 조직에서 설정합니다.
- 사원·팀장은 월별 휴가 0.8, 특근 0.6, 품의 0.4 확률로 양식별 최대 한 건을 냅니다. 대표는 휴가 0.3, 품의 0.2, 특근 0입니다. 사원·월·양식별 난수를 독립적으로 초기화해 같은 기간에 속하는 기안은 1·3·5년 데이터에 동일하게 포함됩니다. 해당 월에서 뽑은 시각이 요청한 기간 밖이면 제외합니다. 문서 ID는 시각, 사원 ID, 양식 ID 순으로 붙이므로 기간이 달라지면 ID와 문서번호도 달라질 수 있습니다.
- 기준 시각 직전 14일은 진행 중입니다. 이전 문서는 반려 5%, 회수 2%, 승인 93% 확률을 사용합니다. 대표처럼 활성 결재 단계가 없는 문서는 즉시 승인으로 생성합니다. 진행 중·반려 문서의 차례는 활성 결재 단계 중 하나로 뽑습니다. 반려 뒤의 활성 단계는 WAITING, 회수 문서는 첫 활성 단계 PENDING을 유지합니다. 참조자가 기안자면 그 참조 줄을 제외합니다. 기안과 의사 결정의 시간차는 합성하지 않습니다.
- 제목은 일반 품의의 경우 고정 주제 목록에서 골라 부분 문자열 검색에 필요한 “노트북”을 섞습니다. 제목·문서번호 외 검색 분포는 가정하지 않습니다. 문서번호는 접두어·연도·최소 네 자리 순번으로 채우고, 실제 쓰기 측정에서도 이어서 발급되도록 번호 발급 상태를 맞춥니다.
- 진행 중 문서의 PENDING 한 줄과 현재 단계, 반려 이후 상태, 적재 인원·문서·결재선 수를 확인합니다. JSON에 문서 상태별 비율과 결재자·줄 종류별 분포를 남깁니다.
- 합성 문서는 양식 본문, 이력, 알림, 연차 원장을 적재하지 않습니다. **상세 API는 이 데이터로 쓸 수 없습니다.** 쓰기 측정에서 실제로 생성한 품의는 정상 서비스 경로를 사용해 상세 본문과 이력이 저장됩니다.

## 지표 읽는 법

- 대표·팀장·사원의 배지, 완료함 첫 페이지와 OFFSET 1000, 대기함 첫 페이지, 완료함 “노트북” 검색, 인사 담당의 참조함을 각각 실행합니다. 일반 사원은 내 기안도 조회합니다. 페이지 크기는 20입니다. JSON의 orderedDocumentIds와 resultSha256을 비교하면 동일한 결과로 측정했는지 확인할 수 있습니다. 결과 해시는 객체의 키만 정렬하며, 배열 순서는 유지합니다.
- 전체 호출과 SQL별 지연은 JDBC 왕복, 자료 변환 등 애플리케이션 비용을 포함합니다. HTTP 지연을 나타내지는 않습니다. SQL별 중앙값의 합과 전체 중앙값은 달라질 수 있습니다. 표본 15개의 중앙값과 최대를 기록합니다. 계측기는 SQL 개수와 역할을 고정하지 않으며, 시간 또는 진단용 호출 중 한쪽에만 나온 SQL에는 해당 측정값만 기록합니다.
- `handlerDeltas`는 동일 세션의 SQL 전후 `Handler_read_*` 증가량입니다. 이 값은 스토리지 엔진에 요청한 읽기 연산 횟수이며 결과 행이나 물리 디스크 읽기 수와 다릅니다. 호출 전체와 각 SQL의 전후를 독립적으로 측정합니다. 계측은 연속 상태 조회만으로 값이 바뀌지 않는지, 연결 ID가 유지되는지 확인합니다.
- `ANALYZE FORMAT=JSON`은 실제 쿼리를 별도로 실행합니다. `r_rows`는 노드당 평균 읽기 행 수, `r_loops`는 실행 횟수입니다. 반복을 감안한 대략의 읽기는 두 수를 곱해 봅니다. 여러 쿼리 블록이 있는 배지에는 단일 첫 테이블을 부여하지 않습니다. 원본의 쿼리 블록과 실행되지 않은 노드를 함께 확인합니다. [MariaDB ANALYZE 설명](https://mariadb.com/docs/server/reference/sql-statements/administrative-sql-statements/analyze-and-explain-statements/analyze-format-json)
- 읽기 측정 후 같은 컨테이너에서 6개 관련 테이블의 `ANALYZE TABLE`을 반복합니다. 매회 대표·팀장 완료함과 인사 담당 참조함의 호출 전체 Handler 읽기 수, SQL별 읽기 수와 실행 계획, `mysql.innodb_index_stats`를 저장합니다. 호출 계획 서명은 순번별 SQL 해시와 계획의 테이블 경로·접근 방식·선택 인덱스를 해시한 값입니다. 서명이 같아도 실제 행 수와 예상 비용은 달라질 수 있습니다.
- 읽기와 계획 실험을 마친 뒤 일반 품의를 실제 서비스로 임시 저장하고, 상신·첫 승인·최종 승인을 별도로 잽니다. 메서드 반환까지의 트랜잭션 커밋을 포함합니다. 임시 저장과 인증 토큰 발급은 측정에 포함하지 않습니다. 별도의 품의 흐름에서 단계별 `Handler_write/update` 전역 차이를 잽니다. 한 컨테이너에서 한 요청만 실행하고 진단 조회 자체의 차이가 0인지 확인합니다.

- MariaDB 10.11에서 `Innodb_rows_inserted/updated`는 미지원이므로 JSON에 `null`로 남깁니다. 실제 INSERT·UPDATE 문의 영향 행 수를 JDBC에서 별도로 셉니다. 연결에 `useAffectedRows=true`를 지정해 값이 그대로인 갱신을 제외합니다. 이 대체 지표는 SQL 문의 영향 행 수이며, 엔진 내부의 인덱스 수정 횟수를 세지 않습니다. [MariaDB InnoDB 상태 변수](https://mariadb.com/docs/server/ha-and-performance/optimization-and-tuning/system-variables/innodb-status-variables)
- `DATA_LENGTH/INDEX_LENGTH`는 쓰기 표본을 만들기 전에 `information_schema.TABLES`에서 읽은 바이트입니다. InnoDB가 보고하는 데이터·인덱스에 할당된 크기이며, 단일 쓰기로 바뀐 바이트를 보여 주지 않습니다.
- 결과에는 실제 MariaDB 버전과 컨테이너 이미지 ID를 남깁니다. 전후는 같은 이미지 ID, 시드, 기준 시각, 규모로 각각 반복합니다. 계획이 바뀌면 호출 합계와 계획별 분포를 함께 비교합니다.

단일 장비에서 한 번에 한 요청을 실행한 결과입니다. 운영 동시 부하, 콜드 캐시, 운영 데이터 분포를 대표하지 않습니다. VM CPU·메모리 상태나 MariaDB 패치 버전, 통계 표본에 따라 계획과 지연이 달라질 수 있습니다. 운영에서 인덱스 변경의 가치를 판단하려면 같은 시드와 실행 조건에서 읽기량과 지연을 나란히 보고, 쓰기 비용도 비교합니다.
