# WorkFlow 화면 설계

현재 구현(v1) 다음 단계로 설계한 화면입니다. **v2**는 회사 설정과 근태·정산 고도화, **v3**는 채팅·AI 비서·간편 로그인 구상입니다.
각 화면 오른쪽 위의 `v2 설계안` · `v3 설계안` 표시로 구분합니다. 실제 구현된 화면은 [README](../../README.md)에서 볼 수 있습니다.

<a name="toc"></a>

## 목차

- [01 홈·출근](#home)
- [02 전자결재](#approval)
- [03 근태·연차·정산](#attendance)
- [04 회사 설정](#screens)
- [05 업무·일정](#work)
- [06 전자문서](#docs)
- [07 소통](#comm)
- [08 v3 · 채팅·AI·간편 로그인](#v3)
- [09 모바일](#mobile)

<a name="home"></a>

## 01 홈·출근

출근 판정과 근거가 회사 정책을 따릅니다

### B-6 ① 출근 전

![B-6 ① 출근 전](screens/HomeBefore.webp)

### B-6 ② 출근 확인 · 제시간

![B-6 ② 출근 확인 · 제시간](screens/HomeAfter.webp)

### B-6 ③ 출근 확인 · 지각

![B-6 ③ 출근 확인 · 지각](screens/HomeLate.webp)

[↑ 목차](#toc)

<a name="approval"></a>

## 02 전자결재

외근·정정·휴가 신청과 결재 서명

### B-7 외근·출장·재택 신청

![B-7 외근·출장·재택 신청](screens/FieldWork.webp)

### B-7 출퇴근 정정 신청

![B-7 출퇴근 정정 신청](screens/TimeFix.webp)

### B-8 휴가 신청 · 사유와 증빙

![B-8 휴가 신청 · 사유와 증빙](screens/LeaveRequest.webp)

### v3 결재 손서명

![v3 결재 손서명](screens/SignApprove.webp)

[↑ 목차](#toc)

<a name="attendance"></a>

## 03 근태·연차·정산

신청부터 팀장 수정, 월 마감, 정산까지

### B-9 연장 신청 · 이번 주 남은 시간

![B-9 연장 신청 · 이번 주 남은 시간](screens/OvertimeRequest.webp)

### B-10 내 근무시간과 예상 수당

![B-10 내 근무시간과 예상 수당](screens/MyHours.webp)

### C-11 팀장 근태 수정·미승인 초과 확인

![C-11 팀장 근태 수정·미승인 초과 확인](screens/TeamEdit.webp)

### C-12 월 마감·해제·재정산

![C-12 월 마감·해제·재정산](screens/MonthClose.webp)

### C-13 정산

![C-13 정산](screens/Settlement.webp)

### C-14 급여 기본 정보

![C-14 급여 기본 정보](screens/PayInfo.webp)

[↑ 목차](#toc)

<a name="screens"></a>

## 04 회사 설정

관리자가 정한 정책이 직원 화면에 이어집니다

### A-1 회사 설정 · 근무 정책

![A-1 회사 설정 · 근무 정책](screens/Main.webp)

### A-1 입력 상태 · 시차 출퇴근과 저장 전 검사

![A-1 입력 상태 · 시차 출퇴근과 저장 전 검사](screens/PolicyRules.webp)

### 연결 · 같은 09:24 출근, 정책에 따라

![연결 · 같은 09:24 출근, 정책에 따라](screens/PolicyLink.webp)

### A-2 회사 설정 · 휴가

![A-2 회사 설정 · 휴가](screens/LeavePolicy.webp)

### A-3 회사 설정 · 근무 형태

![A-3 회사 설정 · 근무 형태](screens/ClockPolicy.webp)

### A-4 회사 설정 · 초과근무

![A-4 회사 설정 · 초과근무](screens/OvertimePolicy.webp)

### A-5 회사 설정 · 수당

![A-5 회사 설정 · 수당](screens/PayPolicy.webp)

### 회사 설정 · 근태 마감

![회사 설정 · 근태 마감](screens/ClosePolicy.webp)

[↑ 목차](#toc)

<a name="work"></a>

## 05 업무·일정

프로젝트 일정을 한눈에 봅니다

### D-1 프로젝트 일정

![D-1 프로젝트 일정](screens/ProjectRoadmap.webp)

[↑ 목차](#toc)

<a name="docs"></a>

## 06 전자문서

파일 올리기에서 서명 완료까지

### E-1 전자문서 · 보낸 문서 현황

![E-1 전자문서 · 보낸 문서 현황](screens/ContractList.webp)

### E-2 전자문서 · 파일 올리기

![E-2 전자문서 · 파일 올리기](screens/DocUpload.webp)

### E-3 전자문서 · 찾은 칸 확인

![E-3 전자문서 · 찾은 칸 확인](screens/ContractTemplate.webp)

### E-4 전자문서 · 보내기

![E-4 전자문서 · 보내기](screens/ContractSend.webp)

### E-5 전자문서 · 직원 서명

![E-5 전자문서 · 직원 서명](screens/ContractSign.webp)

### E-6 전자문서 · 서명 완료

![E-6 전자문서 · 서명 완료](screens/ContractDone.webp)

[↑ 목차](#toc)

<a name="comm"></a>

## 07 소통

공지·설문, 업무 보고, 게시판

### F-1 공지·설문 · 직원 목록과 응답

![F-1 공지·설문 · 직원 목록과 응답](screens/NoticeList.webp)

### F-2 공지·설문 · 쓰기

![F-2 공지·설문 · 쓰기](screens/NoticeCompose.webp)

### F-3 공지·설문 · 결과와 미응답

![F-3 공지·설문 · 결과와 미응답](screens/NoticeResult.webp)

### F-4 업무 보고 · 쓰기

![F-4 업무 보고 · 쓰기](screens/ReportWrite.webp)

### F-5 업무 보고 · 팀장 확인

![F-5 업무 보고 · 팀장 확인](screens/ReportStatus.webp)

### F-6 게시판 · 목록

![F-6 게시판 · 목록](screens/Board.webp)

### F-7 게시판 · 처리

![F-7 게시판 · 처리](screens/BoardPost.webp)

[↑ 목차](#toc)

<a name="v3"></a>

## 08 v3 · 채팅·AI·간편 로그인

실시간 협업과 AI, 간편 로그인

### v3-1 채팅

![v3-1 채팅](screens/Chat.webp)

### v3-2 ① 홈 AI 브리핑

![v3-2 ① 홈 AI 브리핑](screens/AiBriefing.webp)

### v3-2 ② AI 채팅 · 새 대화

![v3-2 ② AI 채팅 · 새 대화](screens/AiHome.webp)

### v3-2 ③ AI 채팅 · 확인하고 보내기

![v3-2 ③ AI 채팅 · 확인하고 보내기](screens/AiChat.webp)

### v3-2 ④ AI 채팅 · 보낸 뒤

![v3-2 ④ AI 채팅 · 보낸 뒤](screens/AiChatDone.webp)

### v3-3 사내 규정 질문

![v3-3 사내 규정 질문](screens/RuleQa.webp)

### v3-4 ① Face ID 로그인

![v3-4 ① Face ID 로그인](screens/PasskeyLogin.webp)

### v3-4 ② 로그인 기기 관리

![v3-4 ② 로그인 기기 관리](screens/PasskeyDevices.webp)

### v3 AI 비서 캐릭터 플로

![v3 AI 비서 캐릭터 플로](screens/MascotSheet.webp)

[↑ 목차](#toc)

<a name="mobile"></a>

## 09 모바일

직원이 휴대폰으로 하는 일

<table>
<tr><td align="center" valign="top"><b>M-1 홈 · 출근 전</b><br><img src="screens/MobileHome.webp" width="200" alt="M-1 홈 · 출근 전"></td><td align="center" valign="top"><b>M-2 출근 확인</b><br><img src="screens/MobileHomeDone.webp" width="200" alt="M-2 출근 확인"></td><td align="center" valign="top"><b>M-3 휴가 신청</b><br><img src="screens/MobileLeave.webp" width="200" alt="M-3 휴가 신청"></td><td align="center" valign="top"><b>M-4 문서 서명</b><br><img src="screens/MobileSign.webp" width="200" alt="M-4 문서 서명"></td></tr>
<tr><td align="center" valign="top"><b>M-5 결재함 (팀장)</b><br><img src="screens/MobileInbox.webp" width="200" alt="M-5 결재함 (팀장)"></td><td align="center" valign="top"><b>M-6 승인 (팀장)</b><br><img src="screens/MobileApprove.webp" width="200" alt="M-6 승인 (팀장)"></td><td align="center" valign="top"><b>M-7 일정</b><br><img src="screens/MobileCalendar.webp" width="200" alt="M-7 일정"></td><td align="center" valign="top"><b>M-8 공지·설문</b><br><img src="screens/MobileNotice.webp" width="200" alt="M-8 공지·설문"></td></tr>
</table>
[↑ 목차](#toc)
