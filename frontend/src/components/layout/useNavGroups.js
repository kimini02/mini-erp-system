import { useMemo } from 'react';
import { useAuthStore } from '@/store/authStore';
import { useAssistantStore } from '@/store/assistantStore';
import { getRoleInfo } from '@/lib/roles';
import { hasPermission } from '@/lib/permissions';
import { getNavigation } from './navigation';

/** 로그인한 사람의 권한에 맞는 사이드바 메뉴 그룹 */
export function useNavGroups() {
  const user = useAuthStore((s) => s.user);
  const permissions = useAuthStore((s) => s.permissions);
  const demo = useAuthStore((s) => s.demo);
  const { isChief, isTeamLeader } = getRoleInfo(user);
  const assistant = useAssistantStore((s) => s.available === true) && !demo;

  return useMemo(
    () =>
      getNavigation({
        can: (menu, action = 'V') => hasPermission(permissions, menu, action),
        isChief,
        isTeamLeader,
        assistant,
      }),
    [permissions, isChief, isTeamLeader, assistant],
  );
}
