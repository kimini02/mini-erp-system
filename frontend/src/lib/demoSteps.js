import { approvalInboxApi } from '@/api/approval';
import { projectApi } from '@/api/project';

/**
 * 시연 안내 카드 8단계 (docs: 시연 해보기 명세 2·3장).
 * - path: [다음]을 누르면 이동할 화면. 문서·프로젝트처럼 번호가 있는 화면은 서버에서 찾아 옵니다.
 * - target: 누를 곳. 화면 요소의 data-demo 값과 같습니다. 역할에 따라 달라질 수 있습니다.
 * 수치는 docs/troubleshooting/M6-03-approval-inbox-badge-depth.md 에 있는 값만 씁니다.
 */

const pad = (n) => String(n).padStart(2, '0');

/** 오늘 이후 가장 가까운 평일(주말에 시연해도 휴가 날짜를 미리 채워 주려고) */
function nextWorkday() {
  const day = new Date();
  day.setDate(day.getDate() + 1);
  while (day.getDay() === 0 || day.getDay() === 6) day.setDate(day.getDate() + 1);
  return `${day.getFullYear()}-${pad(day.getMonth() + 1)}-${pad(day.getDate())}`;
}

async function firstId(request) {
  try {
    const page = await request;
    return page?.content?.[0]?.id ?? null;
  } catch {
    return null;
  }
}

export const DEMO_STEPS = [
  {
    title: '출근 판정',
    built: '출근 시각을 그날의 근무시간 기준으로 판정하고, 판정 근거를 남겨요.',
    tryIt: '홈에서 [출근하기]를 눌러 보세요.',
    resolve: async () => ({ path: '/home' }),
    target: () => 'clock-in',
  },
  {
    title: '휴가 기안과 결재선',
    built:
      '결재선을 회사 규칙으로 자동 구성하고, 차감 일수와 남는 연차를 미리 보여 줘요. 상신하면 결재선 고정과 연차 예약이 한 트랜잭션으로 처리돼요.',
    tryIt: '날짜를 고르고 사유를 쓴 뒤 [상신]을 눌러 보세요.',
    resolve: async () => ({ path: `/approvals/new?form=LEAVE&date=${nextWorkday()}` }),
    target: () => 'draft-submit',
  },
  {
    title: '결재 대기 배지',
    built: '배지는 대기 건수만 세요. 5년치 기준으로 한 번 읽는 양이 368,346 → 326으로 줄었어요.',
    tryIt: '위 띠의 [팀장으로 보기]를 누르고, 결재함의 대기 배지를 확인해 보세요.',
    resolve: async () => ({ path: '/approvals' }),
    target: (role) => (role === 'LEADER' ? 'approvals-badge' : 'demo-switch'),
  },
  {
    title: '승인과 연차 확정',
    built: '승인하면 연차가 예약에서 사용으로 확정돼요. 동시에 승인하면 잠금으로 순서를 세우고, 겹치면 409로 안내해요.',
    tryIt: '[승인]을 누른 뒤, [사원으로 보기]로 바꿔 남은 연차를 확인해 보세요.',
    resolve: async (role) => {
      const id = await firstId(approvalInboxApi.list({ box: role === 'LEADER' ? 'todo' : 'mine', page: 0, size: 1 }));
      return id
        ? { path: `/approvals/${id}` }
        : { path: '/approvals', note: '결재할 문서가 아직 없어요. 2단계에서 휴가를 상신해 주세요.' };
    },
    target: (role) => (role === 'LEADER' ? 'approve' : 'demo-switch'),
  },
  {
    title: '자기 승인 방지',
    built: '본인을 결재자로 지정하는 요청은 서버가 거절해요. 화면이 아니라 서버가 막아요.',
    tryIt: '[결재선 바꾸기]를 눌러 본인을 결재자로 넣어 보세요. 화면이 막지 않아도 서버가 한 번 더 거절해요.',
    resolve: async () => ({ path: '/approvals/new?form=GENERAL' }),
    target: () => 'line-panel',
  },
  {
    title: '근태 판정 근거',
    built: '날짜 칸을 누르면 판정 근거(기준 시각·유예·적용 근무시간)를 보여 줘요.',
    tryIt: '월간 근태표에서 강태오의 오늘 칸을 눌러 보세요.',
    // 판정 근거 창은 월간 근태표(팀장 화면)에 있어서, 사원으로 보고 있었다면 팀장으로 바꿔 줍니다.
    needsRole: 'LEADER',
    resolve: async () => ({ path: '/attendance/monthly' }),
    target: () => 'monthly-today',
  },
  {
    title: '프로젝트 보드',
    built: '같은 카드를 다른 화면에서 먼저 옮겼다면 409로 막아요.',
    tryIt: '카드를 끌어 다른 열로 옮겨 보세요.',
    resolve: async () => {
      const id = await firstId(projectApi.list({ page: 0, size: 1 }));
      return id ? { path: `/projects/${id}/board` } : { path: '/projects' };
    },
    target: () => 'board-card',
  },
  {
    title: '마무리',
    built: '시연에서 막아 둔 것과 이유예요.',
    tryIt: null,
    resolve: async () => ({ path: null }),
    target: () => null,
    final: true,
  },
];

/** 8번 카드에 그대로 보여 주는 "막아 둔 것과 이유" (명세 3장) */
export const DEMO_BLOCKED_LIST = [
  {
    what: '메일이 나가는 기능 (사원 등록·초대·아이디 찾기·비밀번호 재설정)',
    why: '모르는 주소로 메일이 나가지 않게 (보안)',
  },
  {
    what: '비밀번호·역할·권한·부서·양식·공휴일 변경',
    why: '다른 방문자와 운영 데이터를 지키려고 (보안)',
  },
  {
    what: '근태표 엑셀 내보내기, 재판정',
    why: '서버 한 대(t3.small)의 CPU를 아끼려고 (비용)',
  },
];

export const DEMO_LINKS = [
  { label: '시연 영상', href: 'https://drive.google.com/file/d/1sIPjX9o9AxkCszERPaHUrsXKJVRKu6YB/view' },
  { label: 'GitHub', href: 'https://github.com/kimini02/workflow-groupware' },
  {
    label: '문제 해결 기록',
    href: 'https://github.com/kimini02/workflow-groupware/tree/main/docs/troubleshooting',
  },
];
