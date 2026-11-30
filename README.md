# WorkFlow

전자결재와 근태·연차 업무를 통합 관리하는 사내 그룹웨어

![WorkFlow 사원 홈 화면](docs/images/home.png)

<sub>사원 홈 화면. 표시된 이름과 기록은 시연용 합성 데이터입니다.</sub>

- 운영 주소: https://workflow-groupware.duckdns.org (2026-12-11까지 운영, 로그인 계정은 공개하지 않습니다)
<!-- 시연 영상 링크: 사용자 제공 예정 -->

## Overview

WorkFlow는 휴가 승인이 연차 차감으로 이어지듯, 결재 결과가 근태·연차 기록에 어긋남 없이 반영되는 그룹웨어를 목표로 한 개인 프로젝트입니다.
2026년 8월 팀 프로젝트 "Mini ERP"의 코드를 출발점으로 삼았고, 10월부터 혼자 요구사항과 설계(ERD, 아키텍처, API)를 다시 잡아 새로 만들었습니다.
출발점이 된 8월 저장소에는 팀원들의 작업이 남아 있습니다: [프런트엔드](https://github.com/JangSeonguk1011/mini-erp-system_frontend) · [백엔드](https://github.com/kimini02/mini-erp-system-backend)

| 현재 코드 | 전체 줄 | 남은 8월 코드 | 그중 실질 코드 |
| --- | ---: | ---: | ---: |
| 백엔드 운영 코드 (`backend/src/main`) | 13,607 | 2,504 (18.4%) | 약 1,029 |
| 프런트엔드 (`frontend/src`) | 17,115 | 245 (1.4%) | 약 115 |

<sub>2026-11-30 `d229a33` 기준, 이미지 제외. `git blame`의 작성 시각이 2026-10-01(UTC)보다 이른 줄을 셌고, 실질 코드는 import·package·어노테이션·괄호·빈 줄을 뺀 줄입니다. 형식만 바꾼 커밋을 건너뛰고 세면 백엔드는 2,841줄(실질 약 1,333줄)입니다.</sub>

Claude Code와 Codex를 설계 검토, 구현, 실험 코드 작성에 적극적으로 사용했습니다. 무엇을 문제로 볼지, 어떤 대안을 채택할지, 측정 결과를 어떻게 해석할지는 직접 정했고, AI가 쓴 코드도 같은 테스트와 리뷰 기준을 통과해야 병합했습니다.

## Key Features

**전자결재**<br>
휴가·특근·근태 정정·일반 품의를 기안하면 부서장 규칙에 따라 결재선이 만들어집니다. 상신부터 승인·반려·회수·재기안까지 결재함에서 이어집니다.

**근태·연차**<br>
출퇴근은 서버 시각으로 기록하고 결근은 매일 배치로 판정합니다. 휴가와 근태 정정이 승인되면 연차 원장과 근태 기록이 같은 트랜잭션에서 바뀝니다.

**조직·권한**<br>
부서 트리, 직급, 근무시간, 공휴일을 관리합니다. 역할마다 메뉴별 권한과 데이터 범위(본인·부서·하위 부서·전체)를 정합니다.

**계정**<br>
등록한 사원은 초대 메일의 링크로 첫 비밀번호를 정합니다. 아이디 찾기와 비밀번호 재설정도 메일로 처리합니다.

**홈·업무**<br>
홈에서 결재 대기, 내 업무, 팀 일정을 확인합니다. 앱 안 알림, 프로젝트 칸반 보드, 캘린더를 제공합니다.

## System Architecture

![WorkFlow 시스템 아키텍처](docs/images/architecture.png)
<!-- 그림: 사용자 제공 예정 -->

- React SPA가 `/api/v1` REST API를 JWT와 함께 호출합니다. Spring Boot 애플리케이션 하나가 요청마다 토큰 버전·계정 상태와 메뉴 권한을 확인하고, 조회에 데이터 범위를 적용합니다.
- 업무 도메인은 조직·권한, 전자결재, 근태·연차, 프로젝트·업무, 알림입니다. 결재 결과에 따른 연차·근태 반영과 알림 저장은 결재와 같은 트랜잭션에서 처리합니다.
- 업무 데이터는 MariaDB에 둡니다. Redis는 초대·비밀번호 재설정에 쓰는 토큰과 인증번호, 메일 요청 횟수에만 씁니다.
- 초대와 계정 찾기 메일은 커밋 뒤 외부 SMTP로 보내고, 결근 판정·연차 부여·마감 알림은 매일 배치로 실행합니다.

## Deployment

![WorkFlow 배포 구성](docs/images/deployment.png)
<!-- 그림: 사용자 제공 예정 -->

System Architecture가 코드의 논리 구조라면, 이 절은 실제 서버 배치와 배포·백업 경로를 다룹니다.

| 항목 | 구성 |
| --- | --- |
| 서버 | AWS EC2 t3.small, Ubuntu 24.04. 계정의 리전이 고정돼 시드니를 사용 |
| 실행 | Spring Boot jar를 systemd 서비스로 실행. MariaDB 10.11과 Redis는 같은 서버 |
| 공개 범위 | 80·443만 전체 공개, SSH는 관리자 IP만. 앱·DB·Redis는 서버 안에서만 접속 |
| 도메인·HTTPS | DuckDNS 도메인, Let's Encrypt 인증서. HTTP 요청은 HTTPS로 이동 |
| 리버스 프록시 | nginx. 정적 파일 제공, `/api` 프록시, 인증 API 요청 제한(IP당 분당 10회), 앱 장애 시 점검 페이지 |
| 배포 | 로컬 빌드 → 업로드 → 링크 교체·재시작 → 헬스 체크. 실패하면 이전 릴리스로 자동 복귀 |
| 되돌리기 | 로컬 스크립트로 직전 릴리스 복귀. DB 스키마는 되돌리지 않음 |
| 백업·복구 | 매일 03:30(KST) 덤프를 서버에 7세트 보관, 임시 DB 복구 리허설, 로컬 내려받기는 수동 |
| 로그·점검 | nginx 접근 로그, 느린 쿼리 로그, journald, sysstat, 배치 점검 타이머 |

2026-11-27에 배포했고 12-11까지 운영할 예정입니다. 배포 당일 로그인, 초대 메일, 백업·복구 리허설은 확인했지만 가용성·부하·장애 대응 같은 운영 안정성은 검증하지 않았습니다.
운영 서버는 11-27 배포 버전이라, 아래 Troubleshooting의 409 응답과 배지 개선은 아직 반영되지 않았습니다(2026-11-30 기준).
`develop`·`main` 대상 PR과 push에서는 GitHub Actions가 백엔드 테스트와 프런트 lint·build를 실행합니다. 자동 배포(CD)는 구성하지 않았고, Docker는 테스트와 로컬 복구 확인에만 씁니다. 명령과 절차는 [배포 문서](deploy/README.md)에 있습니다.

## Troubleshooting

### 1. 전자결재 동시성 제어

- **Problem** — 이전 구조를 재현하면 같은 문서의 동시 승인 두 건이 10회 모두 성공했습니다(승인 2번, 연차 차감 1번).
- **Solution** — 사용자·문서번호·문서 행을 정해진 순서로 잠그고, 조건부 갱신과 version, `READ COMMITTED`를 적용했습니다. 교착과 잠금 대기 초과의 응답은 500에서 409 "다시 시도" 안내로 바꿨습니다.
- **Result** — 장치를 하나씩 바꾼 실험(변형 6 × 시나리오 5 × 10회)
  - 현재 구성은 정합성 위반이 없었습니다.
  - 격리 수준만 `REPEATABLE READ`로 바꾸면, 잔여 2일에서 2일짜리 두 건을 동시에 상신했을 때 잔여가 −2일이 됐습니다(10/10).
  - 서로의 문서를 동시에 승인·상신하면 현재 순서에서도 교착이 각각 20/20 났습니다. 교착 자체는 v2 과제입니다.
  - 운영에서는 DB 잠금 대기 제한(50초)이 화면의 요청 제한(10초)과 nginx 제한(30초)보다 길어, 대기 초과의 409는 화면에 닿지 않습니다.
- **Details** — [동시성 제어](docs/troubleshooting/M2-4-document-concurrency.md) · [장치 제거 실험](docs/troubleshooting/M2-4-concurrency-depth.md) · [409 응답](docs/troubleshooting/KI-18-lock-conflict-response.md)

### 2. 결재함 배지 조회 비용

- **Problem** — 60초마다 호출되는 배지가 결재함 6개를 모두 셌습니다. 5년치 합성 데이터의 대표 계정은 1회에 행 읽기 368,346회(약 45ms)로, 완료함 목록(272,238회, 약 105~118ms)보다 많았습니다.
- **Solution** — 배지를 대기함 하나로 줄였습니다. 인덱스와 SQL 재작성으로 6개를 유지하는 대안은 가장 적게 읽는 안도 45,490회였고 데이터가 쌓일수록 늘었습니다.
- **Result** — 배지 1회의 행 읽기가 368,346회에서 326회로 줄었습니다(개발 장비 약 0.5ms). 대신 나머지 탭의 숫자는 없앴습니다. 완료함 목록 개선은 v2로 미뤘습니다.
- **Details** — [채택 기록](docs/troubleshooting/M6-03-approval-inbox-adoption.md) · [기준선](docs/troubleshooting/M6-03-approval-inbox-baseline.md) · [원인과 대안 비교](docs/troubleshooting/M6-03-approval-inbox-badge-depth.md)

### 3. 도메인 불변식과 자기 승인 방지

- **Problem** — 본인 결재 단계를 건너뛰는 규칙 때문에 팀장의 특근이 결재자 없이 승인됐고, 결재자로 본인만 지정해도 즉시 승인됐습니다.
- **Solution** — 부서장 본인 단계는 상위 부서장에게 올리고(그 사이가 공석이라 찾지 못하면 상신 거절), 직접 지정에서는 본인을 거절합니다. 결재자가 0명이면 기안자가 자기 부서부터 최상위까지 모두 부서장일 때만 승인합니다. 본인 제외를 끈 규칙 결재선은 본인 결재를 남깁니다.
- **Result** — 개발 중 발견해 고쳤습니다. 회귀 테스트 33개 중 수정 전 26개가 실패했고 수정 후 모두 통과했습니다. 직접 지정 검사와 0명 검사는 하나만 꺼도 테스트가 실패해 서로를 대신하지 못함을 확인했습니다.
- **Details** — [부서장 본인 상향](docs/troubleshooting/KI-15-self-approval-escalation.md) · [결재자 0명 규칙](docs/troubleshooting/KI-17-self-approval-invariant.md)

## Tech Stack

| 분야 | 기술 |
| --- | --- |
| Frontend | JavaScript, React 18, Vite 6, React Router 6, Zustand 5, Axios, Tailwind CSS 3 |
| Backend | Java 17, Spring Boot 3.5.13, Spring Security, JWT, JdbcTemplate, Spring Data JPA, Flyway |
| Database | MariaDB 10.11, Redis |
| Infrastructure | AWS EC2, Ubuntu 24.04, nginx, systemd, Let's Encrypt, DuckDNS |
| Testing | JUnit 5, Spring Boot Test, Testcontainers, H2, ESLint |
| CI | GitHub Actions |

데이터 접근은 대부분 SQL을 직접 작성해 `JdbcTemplate`으로 실행하고, Spring Data JPA는 일부에만 씁니다.

## Documentation

| 문서 | 내용 |
| --- | --- |
| [Getting Started](docs/dev-setup.md) | 로컬 실행, 테스트, 최초 관리자 계정 |
| [System Architecture](backend/md/11-architecture.md) | 모듈 경계, 트랜잭션, 권한 처리 |
| [ERD](backend/md/10-erd-v2.md) | 테이블 설계 |
| API | [조직·권한](backend/md/12-rest-api-v2-m1.md) · [전자결재](backend/md/13-rest-api-v2-m2.md) · [근태·휴가](backend/md/14-rest-api-v2-m3.md) · [홈·프로젝트](backend/md/15-rest-api-v2-m4.md) · [공통 규칙(2장)](backend/md/03-rest-api.md) |
| [Deployment Guide](deploy/README.md) | 서버 설치, 배포·되돌리기, 백업·복구 |
| [Troubleshooting](docs/troubleshooting) | 단계별 문제 해결 기록 |
| [Contributing](CONTRIBUTING.md) | 브랜치·커밋·PR 규칙, [CI](.github/workflows/ci.yml) 통과 기준, 로컬 확인 명령 |
