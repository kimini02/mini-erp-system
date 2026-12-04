import { useState } from 'react';
import { assistantApi } from '@/api/assistant';
import { FEEDBACK_REASONS } from '@/lib/assistant';
import { getErrorCode, getErrorMessage } from '@/lib/errors';
import { toast } from '@/lib/toast';
import { Button } from '@/components/ui';

/** 답 아래 "복사"와 "답이 틀렸어요". 틀림 표시는 이유 코드만 보내며 한 답에 한 번입니다. */
export default function AnswerActions({ answer, requestId }) {
  const [step, setStep] = useState('idle'); // idle | choosing | sending | done

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(answer);
      toast.success('답을 복사했어요.');
    } catch {
      toast.error('복사하지 못했어요. 글을 끌어서 복사해 주세요.');
    }
  };

  const send = async (reason) => {
    setStep('sending');
    try {
      await assistantApi.feedback(requestId, reason);
      setStep('done');
    } catch (error) {
      // 이미 보낸 답이면 다시 고르게 하지 않습니다.
      if (getErrorCode(error) === 'DUPLICATE_RESOURCE') {
        setStep('done');
        return;
      }
      toast.error(getErrorMessage(error, '보내지 못했어요. 잠시 뒤 다시 눌러 주세요.'));
      setStep('choosing');
    }
  };

  return (
    <div className="mt-2">
      <div className="flex flex-wrap items-center gap-1">
        <Button variant="ghost" size="sm" onClick={copy}>
          복사
        </Button>
        {/* 기록 번호가 없으면(기록 저장 실패) 표시할 대상이 없습니다. */}
        {requestId && step !== 'done' && (
          <Button
            variant="ghost"
            size="sm"
            aria-expanded={step !== 'idle'}
            onClick={() => setStep(step === 'idle' ? 'choosing' : 'idle')}
          >
            답이 틀렸어요
          </Button>
        )}
        {step === 'done' && (
          <span role="status" className="px-2 text-[13px] text-gray-500">
            알려 줘서 고마워요
          </span>
        )}
      </div>
      {(step === 'choosing' || step === 'sending') && (
        <div role="group" aria-label="틀린 이유" className="mt-2 flex flex-wrap gap-2">
          {FEEDBACK_REASONS.map((reason) => (
            <Button
              key={reason.value}
              variant="secondary"
              size="sm"
              disabled={step === 'sending'}
              onClick={() => send(reason.value)}
            >
              {reason.label}
            </Button>
          ))}
        </div>
      )}
    </div>
  );
}
