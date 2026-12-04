import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { AlertCircle, HelpCircle, Info } from 'lucide-react';
import { REFUSE_TITLES, SLOW_AFTER_MS, formatReceivedAt } from '@/lib/assistant';
import { Spinner } from '@/components/ui';
import AnswerActions from './AnswerActions';
import Flo from './Flo';

function Waiting() {
  const [slow, setSlow] = useState(false);
  useEffect(() => {
    const timer = setTimeout(() => setSlow(true), SLOW_AFTER_MS);
    return () => clearTimeout(timer);
  }, []);
  return (
    <p className="flex items-center gap-2 py-1.5 text-sm text-gray-500">
      <Spinner size={16} />
      {slow ? '조금 더 걸리고 있어요' : '답을 만드는 중…'}
    </p>
  );
}

const noticeStyles = {
  refuse: { box: 'bg-gray-100 text-gray-600', icon: Info },
  clarify: { box: 'border border-blue-200 bg-blue-50 text-gray-800', icon: HelpCircle },
  failed: { box: 'border border-amber-200 bg-amber-50 text-gray-800', icon: AlertCircle },
  error: { box: 'border border-red-200 bg-red-50 text-red-700', icon: AlertCircle },
};

function Notice({ tone, title, children }) {
  const { box, icon: Icon } = noticeStyles[tone];
  return (
    <div className={`flex gap-2.5 rounded-xl px-4 py-3 ${box}`}>
      <Icon size={17} className="mt-0.5 shrink-0" />
      <div className="min-w-0">
        {title && <p className="text-[13px] font-semibold">{title}</p>}
        <p className="whitespace-pre-wrap break-words text-sm leading-6">{children}</p>
      </div>
    </div>
  );
}

/** 근거 화면 링크(서버가 이번 질문에서 실제로 조회한 화면만 남김)와 답을 받은 시각. */
function Evidence({ links, receivedAt }) {
  return (
    <p className="mt-1.5 flex flex-wrap items-center gap-x-1.5 gap-y-1 text-[13px] text-gray-500">
      {links.length > 0 && <span>근거</span>}
      {links.map((link) => (
        <Link key={link.path} to={link.path} className="font-medium text-blue-600 underline underline-offset-2">
          {link.label}
        </Link>
      ))}
      <span>
        {links.length > 0 && '· '}
        {formatReceivedAt(receivedAt)} 기준
      </span>
    </p>
  );
}

function Reply({ turn }) {
  if (turn.error) return <Notice tone="error">{turn.error}</Notice>;
  if (!turn.result) return <Waiting />;

  const { status, refuseReason, answer, links = [], requestId } = turn.result;
  if (status === 'FAILED') {
    return <Notice tone="failed">답을 끝까지 만들지 못했어요. 질문을 조금 바꿔 보세요.</Notice>;
  }
  return (
    <>
      {status === 'REFUSE' && (
        <Notice tone="refuse" title={REFUSE_TITLES[refuseReason]}>
          {answer}
        </Notice>
      )}
      {status === 'CLARIFY' && (
        <Notice tone="clarify" title="조금 더 알려 주세요">
          {answer}
        </Notice>
      )}
      {status === 'ANSWER' && <p className="whitespace-pre-wrap break-words py-1 text-[15px] leading-7">{answer}</p>}
      <Evidence links={links} receivedAt={turn.receivedAt} />
      <AnswerActions answer={answer} requestId={requestId} />
    </>
  );
}

/** 답 옆 플로의 표정. 거절·끝까지 못 함·오류는 미안한 얼굴입니다. */
function moodOf(turn) {
  if (turn.error) return 'sorry';
  if (!turn.result) return 'think';
  return ['REFUSE', 'FAILED'].includes(turn.result.status) ? 'sorry' : 'calm';
}

/** 질문 말풍선 하나와 그 답. */
export default function ChatTurn({ turn }) {
  return (
    <li className="space-y-4">
      <div className="flex justify-end">
        <p className="max-w-[85%] whitespace-pre-wrap break-words rounded-2xl bg-gray-200/70 px-4 py-2.5 text-[15px] leading-6">
          {turn.question}
        </p>
      </div>
      <div className="flex gap-3">
        <Flo mood={moodOf(turn)} size={36} />
        <div className="min-w-0 flex-1" aria-live="polite">
          <Reply turn={turn} />
        </div>
      </div>
    </li>
  );
}
