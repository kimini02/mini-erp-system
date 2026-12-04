import { getErrorCode, getErrorMessage } from './errors';

/** 서버 설정(workflow.ai.*)과 같은 값. 서버가 다시 검사하고, 여기서는 화면 안내에 씁니다. */
export const QUESTION_MAX_LENGTH = 300;
const HISTORY_MESSAGES = 6;
const HISTORY_MESSAGE_MAX_LENGTH = 1000;
/** 이 시간이 지나면 기다리는 문구를 바꿉니다. */
export const SLOW_AFTER_MS = 10_000;

export const EXAMPLES = [
  { title: '남은 연차 확인', question: '나 연차 며칠 남았어?' },
  { title: '결재할 문서 보기', question: '내가 결재할 거 있어?' },
  { title: '우리 팀 오늘 휴가자', question: '오늘 우리 팀에 휴가인 사람 있어?' },
  { title: '다음 공휴일', question: '다음 공휴일 언제야?' },
];

/** value는 서버가 받는 이유 코드입니다. */
export const FEEDBACK_REASONS = [
  { value: 'WRONG_NUMBER', label: '숫자·날짜가 틀려요' },
  { value: 'WRONG_PERSON', label: '사람이 틀려요' },
  { value: 'SHOULD_REFUSE', label: '답하면 안 되는 내용이에요' },
  { value: 'OTHER', label: '그 밖의 이유' },
];

export const REFUSE_TITLES = {
  PERMISSION: '볼 수 없는 정보예요',
  SCOPE: '지원하지 않는 질문이에요',
  ACTION: '조회만 할 수 있어요',
};

/**
 * 서버에 함께 보낼 최근 대화. 답을 받은 것만 질문·답 짝으로 넣고(오류·FAILED 제외) 마지막 6개만 보냅니다.
 */
export function buildHistory(turns) {
  return turns
    .filter((turn) => turn.result && turn.result.status !== 'FAILED')
    .flatMap((turn) => [
      { role: 'user', content: turn.question },
      { role: 'assistant', content: turn.result.answer.slice(0, HISTORY_MESSAGE_MAX_LENGTH) },
    ])
    .slice(-HISTORY_MESSAGES);
}

/** 질문 실패 안내. 400·429·503은 서버가 보낸 문장을 그대로 씁니다. retryable이면 질문을 입력창에 되돌려 줍니다. */
export function getAssistantError(error) {
  if (!error?.response) {
    return error?.code === 'ECONNABORTED'
      ? '답이 너무 늦어 기다리기를 멈췄어요. 잠시 뒤 다시 물어봐 주세요.'
      : '서버에 연결하지 못했어요. 인터넷 연결을 확인하고 다시 보내 주세요.';
  }
  const fallback = {
    ASSISTANT_DAILY_LIMIT: '오늘 물어볼 수 있는 횟수를 모두 썼어요. 내일 다시 물어봐 주세요.',
    ASSISTANT_BUSY: '지금 질문이 많아요. 잠시 뒤에 다시 물어봐 주세요.',
    ASSISTANT_UNAVAILABLE: 'AI 비서를 잠시 쓸 수 없어요. 잠시 뒤에 다시 물어봐 주세요.',
  }[getErrorCode(error)];
  return getErrorMessage(error, fallback);
}

const two = (n) => String(n).padStart(2, '0');

/** 답을 받은 브라우저 시각: '12.03 10:20' */
export function formatReceivedAt(date) {
  return `${two(date.getMonth() + 1)}.${two(date.getDate())} ${two(date.getHours())}:${two(date.getMinutes())}`;
}

/** 인사말에 쓰는 이름. 세 글자 한글 이름은 성을 떼고, 그 밖에는 그대로 씁니다. */
export function greetingName(name) {
  return /^[가-힣]{3}$/.test(name || '') ? name.slice(1) : name || '';
}
