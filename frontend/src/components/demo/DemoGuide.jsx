import { useEffect, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { ChevronDown, ChevronUp, ExternalLink, Lock } from 'lucide-react';
import { useAuthStore } from '@/store/authStore';
import { useDemoGuide } from '@/store/demoGuideStore';
import { DEMO_BLOCKED_LIST, DEMO_LINKS, DEMO_STEPS } from '@/lib/demoSteps';
import { Button } from '@/components/ui';

/** 누를 곳(data-demo)을 찾아 테두리를 칩니다. 화면이 늦게 그려져도 잠시 기다립니다. */
function useHighlight(name, deps) {
  useEffect(() => {
    if (!name) return undefined;
    let found = null;
    let tries = 0;
    const timer = setInterval(() => {
      found = document.querySelector(`[data-demo="${name}"]`);
      if (found) {
        found.classList.add('demo-highlight');
        found.scrollIntoView({ block: 'center', behavior: 'smooth' });
        clearInterval(timer);
      } else if (++tries > 40) {
        clearInterval(timer);
      }
    }, 150);
    return () => {
      clearInterval(timer);
      found?.classList.remove('demo-highlight');
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [name, ...deps]);
}

/** 화면 오른쪽 아래 안내 카드: n / 8 · 제목 · 구현한 것 · 해 보기 · [이전][다음] */
export default function DemoGuide() {
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const role = useAuthStore((s) => s.demo?.role);
  const switchDemoRole = useAuthStore((s) => s.switchDemoRole);
  const { step, collapsed, note, go, toggle } = useDemoGuide();
  const [moving, setMoving] = useState(false);
  const current = DEMO_STEPS[Math.min(step, DEMO_STEPS.length - 1)];
  const last = step >= DEMO_STEPS.length - 1;

  useHighlight(current.target(role), [step, role, pathname]);

  const moveTo = async (next) => {
    setMoving(true);
    let nextRole = role;
    let switched = false;
    const needs = DEMO_STEPS[next].needsRole;
    if (needs && needs !== role) {
      const result = await switchDemoRole(needs);
      if (result.success) {
        nextRole = needs;
        switched = true;
      }
    }
    const { path, note: hint } = await DEMO_STEPS[next].resolve(nextRole);
    go(next, hint || (switched ? '이 화면은 팀장이 볼 수 있어서 팀장으로 바꿔 두었어요.' : ''));
    setMoving(false);
    if (path) navigate(path);
  };

  return (
    <aside
      aria-label="시연 안내"
      className="fixed bottom-4 right-4 z-50 w-[min(360px,calc(100vw-2rem))] rounded-xl border border-gray-200 bg-white shadow-overlay"
    >
      <button
        type="button"
        onClick={toggle}
        aria-expanded={!collapsed}
        className="flex w-full items-center gap-2 px-4 py-3 text-left"
      >
        <span className="rounded-full bg-blue-50 px-2 py-0.5 text-xs font-semibold tabular-nums text-blue-700">
          {step + 1} / {DEMO_STEPS.length}
        </span>
        <span className="flex-1 text-sm font-semibold text-gray-900">{current.title}</span>
        {collapsed ? (
          <ChevronUp size={16} className="text-gray-400" />
        ) : (
          <ChevronDown size={16} className="text-gray-400" />
        )}
      </button>

      {!collapsed && (
        <div className="space-y-3 border-t border-gray-100 px-4 py-3.5 text-[13px] leading-relaxed">
          <section>
            <p className="mb-0.5 text-xs font-semibold text-gray-500">
              {current.final ? '막아 둔 것과 이유' : '구현한 것'}
            </p>
            {current.final ? (
              <ul className="space-y-2">
                {DEMO_BLOCKED_LIST.map((item) => (
                  <li key={item.what} className="flex gap-2 text-gray-700">
                    <Lock size={13} className="mt-1 shrink-0 text-gray-400" />
                    <span>
                      {item.what}
                      <br />
                      <span className="text-gray-500">{item.why}</span>
                    </span>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="text-gray-700">{current.built}</p>
            )}
          </section>

          {current.tryIt && (
            <section>
              <p className="mb-0.5 text-xs font-semibold text-gray-500">해 보기</p>
              <p className="text-gray-900">{current.tryIt}</p>
            </section>
          )}

          {current.final && (
            <ul className="flex flex-wrap gap-x-4 gap-y-1">
              {DEMO_LINKS.map((link) => (
                <li key={link.href}>
                  <a
                    href={link.href}
                    target="_blank"
                    rel="noreferrer"
                    className="inline-flex items-center gap-1 font-medium text-blue-700 hover:underline"
                  >
                    {link.label} <ExternalLink size={12} />
                  </a>
                </li>
              ))}
            </ul>
          )}

          {note && <p className="rounded-lg bg-amber-50 px-3 py-2 text-xs text-amber-800">{note}</p>}

          <div className="flex items-center justify-between pt-1">
            <Button size="sm" variant="secondary" disabled={step === 0 || moving} onClick={() => moveTo(step - 1)}>
              이전
            </Button>
            <Button size="sm" disabled={last || moving} loading={moving} onClick={() => moveTo(step + 1)}>
              다음
            </Button>
          </div>
        </div>
      )}
    </aside>
  );
}
