import { Suspense, useEffect, useState } from 'react';
import { Outlet, useLocation } from 'react-router-dom';
import { useAuthStore } from '@/store/authStore';
import { useApprovalStore } from '@/store/approvalStore';
import { useAssistantStore } from '@/store/assistantStore';
import { PageLoader } from '@/components/ui';
import PageErrorBoundary from './PageErrorBoundary';
import ProfileModal from './ProfileModal';
import Sidebar from './Sidebar';
import Topbar from './Topbar';
import DemoBar from '@/components/demo/DemoBar';
import DemoGuide from '@/components/demo/DemoGuide';

/**
 * 로그인 후 모든 화면(관리소장/팀장/사원)이 공유하는 레이아웃
 * 좌측 사이드바 + 상단바 + 본문(Outlet)
 */
export default function AppLayout() {
  const { user } = useAuthStore();
  const demo = useAuthStore((s) => s.demo);
  const permissions = useAuthStore((s) => s.permissions);
  const refresh = useApprovalStore((s) => s.refresh);
  const checkAssistant = useAssistantStore((s) => s.check);
  const [navOpen, setNavOpen] = useState(false);
  const [profileOpen, setProfileOpen] = useState(false);
  const { pathname } = useLocation();

  // 결재 대기 건수·안 읽은 알림 (사이드바 배지, 상단 알림). 1분마다, 창으로 돌아올 때 다시 읽음
  useEffect(() => {
    if (!user || !permissions) return undefined;
    refresh();
    const timer = setInterval(refresh, 60_000);
    const onFocus = () => refresh();
    window.addEventListener('focus', onFocus);
    return () => {
      clearInterval(timer);
      window.removeEventListener('focus', onFocus);
    };
  }, [user, permissions, refresh]);

  // AI 비서 메뉴를 보일지 한 번 확인합니다. 시연 사용자는 서버에서 막혀 있어 묻지 않습니다.
  useEffect(() => {
    if (user && permissions && !demo) checkAssistant();
  }, [user, permissions, demo, checkAssistant]);

  return (
    <div className="min-h-screen bg-gray-50">
      <Sidebar open={navOpen} onClose={() => setNavOpen(false)} />

      <div className="lg:pl-60">
        {demo ? (
          // 시연 띠와 상단바를 함께 붙여, 스크롤해도 남은 시간이 보이게 합니다.
          <div className="sticky top-0 z-20">
            <DemoBar />
            <Topbar onOpenNav={() => setNavOpen(true)} onOpenProfile={() => setProfileOpen(true)} />
          </div>
        ) : (
          <Topbar onOpenNav={() => setNavOpen(true)} onOpenProfile={() => setProfileOpen(true)} />
        )}
        <main className="mx-auto w-full max-w-[1280px] px-4 py-6 sm:px-6 lg:px-8 lg:py-8">
          <PageErrorBoundary resetKey={pathname}>
            <Suspense fallback={<PageLoader />}>
              <Outlet />
            </Suspense>
          </PageErrorBoundary>
        </main>
      </div>

      <ProfileModal isOpen={profileOpen} onClose={() => setProfileOpen(false)} user={user} />
      {demo && <DemoGuide />}
    </div>
  );
}
