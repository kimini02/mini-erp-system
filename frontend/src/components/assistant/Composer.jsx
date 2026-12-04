import { ArrowUp, Lock } from 'lucide-react';
import { QUESTION_MAX_LENGTH } from '@/lib/assistant';
import { cn } from '@/lib/cn';

/**
 * 질문 입력창. Enter 전송, Shift+Enter 줄바꿈.
 * 답을 기다리는 동안(busy)에는 보내기만 잠그고, 다음 질문은 미리 쓸 수 있습니다.
 */
export default function Composer({ value, onChange, onSend, busy, placeholder, rows = 1, showScope, inputRef }) {
  const canSend = !busy && value.trim().length > 0;

  const onKeyDown = (event) => {
    // 한글 조합 중의 Enter는 글자를 확정하는 키라 보내지 않습니다.
    if (event.key !== 'Enter' || event.shiftKey || event.nativeEvent.isComposing || event.keyCode === 229) return;
    event.preventDefault();
    if (canSend) onSend(value);
  };

  return (
    <form
      className="rounded-2xl border border-gray-300 bg-white p-3 shadow-sm focus-within:border-blue-500"
      onSubmit={(event) => {
        event.preventDefault();
        if (canSend) onSend(value);
      }}
    >
      <textarea
        ref={inputRef}
        value={value}
        onChange={(event) => onChange(event.target.value)}
        onKeyDown={onKeyDown}
        rows={rows}
        maxLength={QUESTION_MAX_LENGTH}
        placeholder={placeholder}
        aria-label="질문"
        className="block w-full resize-none border-0 bg-transparent px-1 py-1 text-[15px] leading-6 text-gray-900 outline-none placeholder:text-gray-400"
      />
      <div className="mt-2 flex items-center gap-3">
        {showScope && (
          <span className="inline-flex items-center gap-1.5 rounded-lg bg-gray-100 px-2.5 py-1.5 text-xs text-gray-600">
            <Lock size={13} />
            내가 볼 수 있는 정보만 사용
          </span>
        )}
        <span
          className={cn(
            'ml-auto text-xs tabular-nums',
            value.length >= QUESTION_MAX_LENGTH ? 'text-red-600' : 'text-gray-400',
          )}
        >
          {QUESTION_MAX_LENGTH - value.length}자 남음
        </span>
        <button
          type="submit"
          disabled={!canSend}
          aria-label="보내기"
          className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-blue-600 text-white transition-colors hover:bg-blue-700 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500/40 focus-visible:ring-offset-1 disabled:cursor-not-allowed disabled:bg-blue-200"
        >
          <ArrowUp size={18} />
        </button>
      </div>
    </form>
  );
}
