import { create } from 'zustand';
import { TOKEN_KEY, USER_KEY, DEMO_KEY, GUIDE_KEY } from '@/api/axios';
import { authApi } from '@/api/auth';
import { demoApi } from '@/api/demo';
import { getErrorMessage } from '@/lib/errors';
import { hasPermission, toPermissionMap } from '@/lib/permissions';

const MUST_CHANGE_KEY = 'must_change_password';

const readJson = (key) => {
  try {
    return JSON.parse(localStorage.getItem(key));
  } catch {
    return null;
  }
};

/**
 * 로그인 상태
 * - user: /me 응답 (역할 코드 목록 roles 포함)
 * - permissions: /me/permissions 를 메뉴별로 정리한 것. null 이면 아직 불러오지 않음
 * - 권한은 화면에서 메뉴를 숨기는 용도이고, 최종 판단은 서버가 합니다.
 */
const toDemo = (demo) => ({
  expiresAt: demo.expiresAt,
  role: demo.role,
  writeLimit: demo.writeLimit,
  writesRemaining: demo.writesRemaining,
});

export const useAuthStore = create((set, get) => ({
  user: readJson(USER_KEY),
  /** 시연 중이면 { expiresAt, role, writeLimit, writesRemaining }, 아니면 null */
  demo: readJson(DEMO_KEY),
  isAuthenticated: !!localStorage.getItem(TOKEN_KEY),
  mustChangePassword: localStorage.getItem(MUST_CHANGE_KEY) === 'true',
  permissions: null,
  sessionError: null,

  login: async ({ userId, password }) => {
    try {
      const result = await authApi.login(userId, password);
      localStorage.setItem(TOKEN_KEY, result.accessToken);
      localStorage.setItem(USER_KEY, JSON.stringify(result.user));
      localStorage.setItem(MUST_CHANGE_KEY, String(!!result.mustChangePassword));
      set({
        user: result.user,
        isAuthenticated: true,
        mustChangePassword: !!result.mustChangePassword,
        permissions: null,
      });

      if (!result.mustChangePassword) await get().loadSession();
      return { success: true, mustChangePassword: !!result.mustChangePassword };
    } catch (error) {
      return { success: false, message: getErrorMessage(error, '아이디 또는 비밀번호를 확인해주세요.') };
    }
  },

  /** 시연 해보기: 방문자 전용 시연 공간을 만들고 사원으로 들어갑니다. */
  startDemo: async () => {
    try {
      return await get().applyDemo(await demoApi.start());
    } catch (error) {
      return {
        success: false,
        message: getErrorMessage(error, '시연을 시작하지 못했습니다. 잠시 뒤 다시 시도해 주세요.'),
      };
    }
  },

  /** 같은 시연 공간 안에서 사원 ↔ 팀장으로 바꿉니다. */
  switchDemoRole: async (role) => {
    try {
      return await get().applyDemo(await demoApi.switchRole(role));
    } catch (error) {
      return { success: false, message: getErrorMessage(error, '역할을 바꾸지 못했습니다.') };
    }
  },

  /** 시연 시작·역할 바꾸기 응답을 로그인 상태로 옮깁니다. */
  applyDemo: async (result) => {
    localStorage.setItem(TOKEN_KEY, result.accessToken);
    localStorage.setItem(USER_KEY, JSON.stringify(result.user));
    localStorage.setItem(MUST_CHANGE_KEY, 'false');
    localStorage.setItem(DEMO_KEY, JSON.stringify(toDemo(result.demo)));
    set({
      user: result.user,
      isAuthenticated: true,
      mustChangePassword: false,
      demo: toDemo(result.demo),
      permissions: null,
    });
    await get().loadSession();
    return { success: true };
  },

  /** 남은 시간·남은 입력 횟수를 서버 값으로 맞춥니다. */
  syncDemo: async () => {
    try {
      const status = await demoApi.status();
      const demo = toDemo(status);
      localStorage.setItem(DEMO_KEY, JSON.stringify(demo));
      set({ demo });
    } catch {
      // 401이면 axios가 로그인 화면으로 보냅니다.
    }
  },

  /** 시연 끝내기: 서버에서 바로 만료 처리하고 로그인 화면으로 돌아갑니다. */
  endDemo: async () => {
    try {
      await demoApi.end();
    } catch {
      // 이미 끝난 시연이어도 로그인 화면으로 돌아갑니다.
    }
    localStorage.removeItem(TOKEN_KEY);
    localStorage.removeItem(USER_KEY);
    localStorage.removeItem(MUST_CHANGE_KEY);
    localStorage.removeItem(DEMO_KEY);
    localStorage.removeItem(GUIDE_KEY);
    window.location.href = '/login?reason=demo-ended';
  },

  /** 새로고침 뒤나 로그인 직후: 내 정보와 권한을 서버에서 다시 읽습니다. */
  loadSession: async () => {
    try {
      const [user, permissions] = await Promise.all([authApi.me(), authApi.myPermissions()]);
      localStorage.setItem(USER_KEY, JSON.stringify(user));
      set({ user, permissions: toPermissionMap(permissions), sessionError: null });
    } catch (error) {
      set({ sessionError: getErrorMessage(error, '로그인 정보를 불러오지 못했습니다.') });
    }
  },

  /** 비밀번호를 바꾸면 서버가 새 토큰을 줍니다(다른 기기의 로그인은 끊김). */
  applyNewToken: (accessToken) => {
    localStorage.setItem(TOKEN_KEY, accessToken);
    localStorage.setItem(MUST_CHANGE_KEY, 'false');
    set({ mustChangePassword: false, permissions: null });
  },

  logout: () => {
    localStorage.removeItem(TOKEN_KEY);
    localStorage.removeItem(USER_KEY);
    localStorage.removeItem(MUST_CHANGE_KEY);
    localStorage.removeItem(DEMO_KEY);
    localStorage.removeItem(GUIDE_KEY);
    set({ user: null, isAuthenticated: false, permissions: null, mustChangePassword: false, demo: null });
    window.location.href = '/login';
  },

  can: (menu, action = 'V') => hasPermission(get().permissions, menu, action),

  scopeOf: (menu) => get().permissions?.[menu]?.scope ?? null,
}));
