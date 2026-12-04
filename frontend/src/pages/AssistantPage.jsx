import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Plus } from 'lucide-react';
import { assistantApi } from '@/api/assistant';
import { useAuthStore } from '@/store/authStore';
import { useAssistantStore } from '@/store/assistantStore';
import { EXAMPLES, buildHistory, getAssistantError, greetingName } from '@/lib/assistant';
import { toast } from '@/lib/toast';
import { Button, EmptyState, PageLoader } from '@/components/ui';
import ChatTurn from '@/components/assistant/ChatTurn';
import Composer from '@/components/assistant/Composer';
import Flo from '@/components/assistant/Flo';

/** 쓸 수 없는 사람이 주소로 들어오면 이유를 알려 주고 홈으로 보냅니다. */
function LeaveToHome({ message }) {
  const navigate = useNavigate();
  const done = useRef(false);
  useEffect(() => {
    if (done.current) return;
    done.current = true;
    toast.info(message);
    navigate('/home', { replace: true });
  }, [message, navigate]);
  return null;
}

/** 대화는 이 컴포넌트의 상태에만 있어, 페이지를 떠나면 사라집니다(서버에도 답을 저장하지 않습니다). */
function Conversation() {
  const user = useAuthStore((s) => s.user);
  const turnOff = useAssistantStore((s) => s.turnOff);
  const [turns, setTurns] = useState([]);
  const [draft, setDraft] = useState('');
  const sending = useRef(false);
  const nextId = useRef(0);
  const inputRef = useRef(null);
  const endRef = useRef(null);
  const busy = turns.some((turn) => !turn.result && !turn.error);
  const started = turns.length > 0;

  useEffect(() => {
    inputRef.current?.focus();
  }, [started]);

  useEffect(() => {
    if (turns.length > 0) endRef.current?.scrollIntoView({ block: 'end', behavior: 'smooth' });
  }, [turns]);

  const send = async (text) => {
    const question = text.trim();
    // 화면이 다시 그려지기 전에 Enter가 두 번 눌려도 한 번만 보냅니다.
    if (!question || sending.current) return;
    sending.current = true;
    const id = ++nextId.current;
    const history = buildHistory(turns);
    const finish = (change) => setTurns((list) => list.map((turn) => (turn.id === id ? { ...turn, ...change } : turn)));
    setTurns((list) => [...list, { id, question }]);
    setDraft('');
    try {
      const result = await assistantApi.chat(question, history);
      finish({ result, receivedAt: new Date() });
    } catch (error) {
      if (error?.response?.status === 404) {
        turnOff();
        return;
      }
      finish({ error: getAssistantError(error) });
      // 다시 보내기 쉽게 질문을 돌려놓습니다(그 사이 새로 쓴 글이 있으면 그대로 둡니다).
      setDraft((current) => current || question);
    } finally {
      sending.current = false;
    }
  };

  const composer = (props) => (
    <Composer value={draft} onChange={setDraft} onSend={send} busy={busy} inputRef={inputRef} {...props} />
  );

  if (!started) {
    return (
      <div className="mx-auto max-w-3xl py-4 sm:py-12">
        <div className="text-center">
          <Flo mood="hello" size={120} className="mx-auto" />
          <h1 className="mt-3 text-2xl font-bold tracking-tight text-gray-900 sm:text-3xl">안녕하세요, 플로예요</h1>
          <p className="mt-2 text-[15px] text-gray-600">{greetingName(user?.name)} 님, 무엇을 도와드릴까요?</p>
        </div>
        <div className="mt-8">
          {composer({ rows: 3, showScope: true, placeholder: '연차, 결재, 휴가자, 공휴일… 편하게 물어보세요' })}
        </div>
        <ul className="mt-4 grid gap-3 sm:grid-cols-2">
          {EXAMPLES.map((example) => (
            <li key={example.title}>
              <button
                type="button"
                onClick={() => send(example.question)}
                className="w-full rounded-xl border border-gray-200 bg-white px-4 py-3 text-left transition-colors hover:border-blue-300 hover:bg-blue-50/50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/40"
              >
                <span className="block text-sm font-semibold text-gray-900">{example.title}</span>
                <span className="mt-0.5 block text-[13px] text-gray-500">“{example.question}”</span>
              </button>
            </li>
          ))}
        </ul>
        <p className="mt-5 text-center text-xs text-gray-500">
          숫자는 회사 기록에서 가져와요. 신청·승인은 하지 않아요.
        </p>
      </div>
    );
  }

  return (
    <div className="mx-auto flex min-h-[calc(100dvh-6.5rem)] max-w-3xl flex-col lg:min-h-[calc(100dvh-7.5rem)]">
      <div className="flex items-center justify-between gap-3 border-b border-gray-200 pb-3">
        <h1 className="text-[15px] font-semibold text-gray-900">AI 비서</h1>
        <Button
          variant="ghost"
          size="sm"
          icon={Plus}
          disabled={busy}
          onClick={() => {
            setTurns([]);
            setDraft('');
          }}
        >
          새 대화
        </Button>
      </div>
      <ul className="flex-1 space-y-8 py-6">
        {turns.map((turn) => (
          <ChatTurn key={turn.id} turn={turn} />
        ))}
      </ul>
      <div className="sticky bottom-0 bg-gray-50 pb-3 pt-2">{composer({ placeholder: '이어서 물어보세요' })}</div>
      <div ref={endRef} />
    </div>
  );
}

export default function AssistantPage() {
  const demo = useAuthStore((s) => s.demo);
  const available = useAssistantStore((s) => s.available);
  const error = useAssistantStore((s) => s.error);
  const check = useAssistantStore((s) => s.check);

  useEffect(() => {
    if (!demo) check();
  }, [demo, check]);

  if (demo) return <LeaveToHome message="시연에서는 AI 비서를 막아 두었어요." />;
  if (available === false) return <LeaveToHome message="지금은 AI 비서를 쓸 수 없어요." />;
  if (available === null) {
    return error ? (
      <div className="flex flex-col items-center py-24">
        <Flo mood="sorry" size={80} />
        <EmptyState
          title="AI 비서에 연결하지 못했어요"
          description="인터넷 연결을 확인하고 다시 시도해 주세요."
          action={<Button onClick={check}>다시 시도</Button>}
          className="py-4"
        />
      </div>
    ) : (
      <PageLoader />
    );
  }
  return <Conversation />;
}
