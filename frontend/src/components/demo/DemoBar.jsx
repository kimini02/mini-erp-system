import { useEffect, useState } from 'react';
import { FlaskConical, LogOut, Repeat } from 'lucide-react';
import { useAuthStore } from '@/store/authStore';
import { useApprovalStore } from '@/store/approvalStore';
import { confirm } from '@/lib/confirm';
import { toast } from '@/lib/toast';
import { Button } from '@/components/ui';

/** 남은 시간을 H:MM:SS로 */
function formatRemaining(ms) {
  const total = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(total / 3600);
  const m = String(Math.floor((total % 3600) / 60)).padStart(2, '0');
  const s = String(total % 60).padStart(2, '0');
  return `${h}:${m}:${s}`;
}

/** 시연 중에만 화면 위에 붙는 띠: 남은 시간 · 팀장/사원으로 보기 · 시연 끝내기 */
export default function DemoBar() {
  const demo = useAuthStore((s) => s.demo);
  const { switchDemoRole, endDemo, syncDemo } = useAuthStore();
  const refresh = useApprovalStore((s) => s.refresh);
  const [now, setNow] = useState(() => Date.now());
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const tick = setInterval(() => setNow(Date.now()), 1000);
    // 남은 입력 횟수와 서버 시각 기준의 남은 시간을 가끔 맞춥니다.
    syncDemo();
    const sync = setInterval(syncDemo, 30_000);
    return () => {
      clearInterval(tick);
      clearInterval(sync);
    };
  }, [syncDemo]);

  const remaining = new Date(demo.expiresAt).getTime() - now;
  const isLeader = demo.role === 'LEADER';
  const writesLow = demo.writesRemaining != null && demo.writesRemaining <= 10;

  const onSwitch = async () => {
    setBusy(true);
    const result = await switchDemoRole(isLeader ? 'EMPLOYEE' : 'LEADER');
    setBusy(false);
    if (!result.success) {
      toast.error(result.message);
      return;
    }
    refresh();
  };

  const onEnd = async () => {
    const ok = await confirm({
      title: '시연을 끝낼까요?',
      description: '시연 공간의 데이터는 바로 지워져요. 다시 해 보려면 로그인 화면에서 "시연 해보기"를 누르세요.',
      confirmText: '시연 끝내기',
    });
    if (ok) endDemo();
  };

  return (
    <div
      role="status"
      className="flex min-h-10 flex-wrap items-center gap-x-3 gap-y-1 bg-blue-600 px-4 py-1.5 text-[13px] text-white sm:px-6 lg:px-8"
    >
      <span className="flex items-center gap-1.5 font-semibold">
        <FlaskConical size={15} /> 시연 중
      </span>
      <span className="tabular-nums text-blue-50">
        남은 시간 <b className="font-semibold text-white">{formatRemaining(remaining)}</b>
      </span>
      {demo.writesRemaining != null && (
        <span className={writesLow ? 'font-medium text-amber-200' : 'text-blue-100'}>
          입력 {demo.writesRemaining}번 남음
        </span>
      )}
      <span className="ml-auto flex items-center gap-1.5">
        <span className="hidden text-blue-100 sm:inline">
          지금은 {isLeader ? '팀장 박준서' : '사원 강태오'}로 보고 있어요
        </span>
        <Button
          size="sm"
          variant="secondary"
          icon={Repeat}
          loading={busy}
          onClick={onSwitch}
          data-demo="demo-switch"
          className="!border-white/40 !bg-white/10 !text-white hover:!bg-white/20"
        >
          {isLeader ? '사원으로 보기' : '팀장으로 보기'}
        </Button>
        <Button
          size="sm"
          variant="secondary"
          icon={LogOut}
          onClick={onEnd}
          className="!border-white/40 !bg-white/10 !text-white hover:!bg-white/20"
        >
          시연 끝내기
        </Button>
      </span>
    </div>
  );
}
