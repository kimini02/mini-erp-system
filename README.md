# WorkFlow

전자결재와 근태·연차 업무를 통합 관리하는 사내 그룹웨어

![WorkFlow 홈 화면](docs/images/home.png)

**개인 프로젝트** · Java 17 · Spring Boot 3.5 · React 18 · MariaDB · Redis

---

## Quick Links

[▶ 직접 해 보기](https://workflow-groupware.duckdns.org) · [▶ 시연 영상 (1분 20초)](https://drive.google.com/file/d/1sIPjX9o9AxkCszERPaHUrsXKJVRKu6YB/view) · [요구사항 명세](https://docs.google.com/spreadsheets/d/149QHn6zBvmO1dFnjhHHhr0CTpgMc_JNDTWBD8RoDeFM/edit?usp=sharing) · [화면 설계](docs/design) · [Troubleshooting](docs/troubleshooting)

**직접 해 보기**: 로그인 화면의 **시연 해보기**를 누르면 가입 없이 나만의 시연 공간(2시간)이 열리고, 안내 카드 8단계를 따라 주요 기능을 눌러 볼 수 있습니다.

## Key Features

### 01. 전자결재

휴가·특근·근태 정정·일반 품의의 결재선 구성부터 상신, 승인, 반려까지 관리합니다.

<p>
<img src="docs/images/features/approval-draft.webp" alt="기안하기" width="49%"> <img src="docs/images/features/approval-document.webp" alt="결재 문서" width="49%">
</p>

<sub>왼쪽: 기안하기 — 양식을 고르면 결재선이 회사 규칙으로 자동 구성 · 오른쪽: 결재 문서 — 결재선·이력과 승인·반려</sub>

### 02. 근태 · 연차 관리

출퇴근 기록과 연차 신청을 관리하고, 결재 결과를 연차 원장 및 근태 데이터에 반영합니다.

<p>
<img src="docs/images/features/attendance-monthly.webp" alt="월간 근태표" width="49%"> <img src="docs/images/features/leave-balance.webp" alt="내 연차" width="49%">
</p>

<sub>왼쪽: 월간 근태표 — 사원 × 날짜 판정 · 오른쪽: 내 연차 — 부여·사용·예약과 연차 원장</sub>

### 03. 조직 · 권한 관리

부서와 사원 정보를 관리하고, 역할에 따른 메뉴 권한과 데이터 접근 범위를 설정합니다.

<p>
<img src="docs/images/features/org-departments.webp" alt="부서 관리" width="49%"> <img src="docs/images/features/org-roles.webp" alt="역할·권한" width="49%">
</p>

<sub>왼쪽: 부서 관리 — 조직도·부서장·근무시간 · 오른쪽: 역할·권한 — 메뉴별 동작 권한과 데이터 범위</sub>

### 04. 프로젝트 · 업무 관리

칸반 보드로 프로젝트별 업무를 관리하고, 캘린더에서 본인의 근태·휴가·특근과 공휴일을 확인합니다.

<p>
<img src="docs/images/features/project-board.webp" alt="프로젝트 보드" width="49%"> <img src="docs/images/features/calendar.webp" alt="캘린더" width="49%">
</p>

<sub>왼쪽: 프로젝트 칸반 보드 · 오른쪽: 캘린더 — 한 달의 근태·휴가·특근</sub>

### 05. 계정 관리

사원 초대, 비밀번호 설정·재설정 등 계정 관리 기능을 제공합니다.

<p>
<img src="docs/images/features/account-register.webp" alt="사원 등록" width="49%"> <img src="docs/images/features/account-find-password.webp" alt="비밀번호 찾기" width="49%">
</p>

<sub>왼쪽: 사원 등록 — 아이디 자동 생성, 초대 메일로 첫 비밀번호 설정 · 오른쪽: 비밀번호 찾기</sub>

---

## System Architecture

![WorkFlow 시스템 아키텍처](docs/images/architecture.png)

## Deployment Architecture

![WorkFlow 배포 아키텍처](docs/images/deployment.png)

AWS EC2 단일 서버 환경에 서비스를 배포했으며, Nginx·systemd를 통한 실행 관리와 데이터베이스 백업·복구 절차를 구성했습니다.

[배포 상세 문서](deploy/README.md)

---

## Troubleshooting

**01. [전자결재 동시성 제어 및 데이터 정합성 검증](docs/troubleshooting/M2-4-concurrency-depth.md)**

**02. [결재함 배지 조회 비용 최적화](docs/troubleshooting/M6-03-approval-inbox-adoption.md)**

**03. [전자결재 자기 승인 방지 및 도메인 불변식 검증](docs/troubleshooting/KI-17-self-approval-invariant.md)**

[전체 트러블슈팅 기록 보기](docs/troubleshooting)

---

## Tech Stack

**Frontend** · React 18, JavaScript, Vite, Tailwind CSS

**Backend** · Java 17, Spring Boot 3.5, Spring Security, JdbcTemplate, JPA

**Database** · MariaDB 10.11, Redis

**Infrastructure** · AWS EC2, Ubuntu, Nginx, systemd

**Testing & CI** · JUnit 5, Testcontainers, GitHub Actions

---

**Documentation** · [ERD](backend/md/10-erd-v2.md) · [Getting Started](docs/dev-setup.md)

**API 명세** · [조직·권한](backend/md/12-rest-api-v2-m1.md) · [전자결재](backend/md/13-rest-api-v2-m2.md) · [근태·휴가](backend/md/14-rest-api-v2-m3.md) · [홈·프로젝트](backend/md/15-rest-api-v2-m4.md)

*기존 Mini ERP 팀 프로젝트의 일부 코드를 기반으로 개인 재설계·개발한 프로젝트입니다. [기존 Frontend](https://github.com/JangSeonguk1011/mini-erp-system_frontend) · [기존 Backend](https://github.com/kimini02/mini-erp-system-backend)*
