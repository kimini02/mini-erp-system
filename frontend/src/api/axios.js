import axios from 'axios';

export const TOKEN_KEY = 'user_token';
export const USER_KEY = 'user_info';
export const DEMO_KEY = 'demo_info';
export const GUIDE_KEY = 'demo_guide';

/**
 * 모든 API 요청이 쓰는 axios 인스턴스.
 * - baseURL: VITE_API_BASE_URL (개발 기본 http://localhost:8080/api/v1, 운영 빌드 기본 /api/v1 — Nginx 같은 출처)
 * - VITE_USE_MOCK=true 이면 M1 API(조직·권한)는 명세와 같은 모양의 가짜 응답을 씁니다.
 */
const instance = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || (import.meta.env.PROD ? '/api/v1' : 'http://localhost:8080/api/v1'),
  timeout: 10000,
  headers: {
    'Content-Type': 'application/json',
    Accept: 'application/json',
  },
});

// 가짜 서버: `npm run dev:mock` 또는 VITE_USE_MOCK=true 일 때만 불러옵니다(배포 빌드에는 포함되지 않음).
// 명세에 없는 요청(연차·프로젝트 등 기존 API)은 실제 서버로 보냅니다.
if (import.meta.env.MODE === 'mock' || import.meta.env.VITE_USE_MOCK === 'true') {
  const realAdapter = axios.getAdapter(instance.defaults.adapter);
  instance.defaults.adapter = async (config) => {
    // 리팩토링 전후 비교용: 목 모드에서 부른 API를 순서대로 남깁니다.
    const query = config.params ? `?${new URLSearchParams(config.params)}` : '';
    (window.__MOCK_CALLS__ ||= []).push(`${(config.method || 'get').toUpperCase()} ${config.url}${query}`);
    const { handleMock } = await import('./mock');
    return handleMock(config, realAdapter);
  };
}

const isAuthRequest = (config) => (config?.url || '').startsWith('/auth/');

// 로그인·초대 링크·비밀번호 찾기(/auth/)에는 토큰을 붙이지 않습니다.
// 남아 있던 만료 토큰 때문에 로그인이나 첫 비밀번호 설정이 막히지 않게 합니다.
instance.interceptors.request.use((config) => {
  const token = localStorage.getItem(TOKEN_KEY);
  if (token && !isAuthRequest(config)) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

instance.interceptors.response.use(
  (response) => response,
  async (error) => {
    // 내려받기(responseType: 'blob')가 실패하면 오류 본문도 Blob으로 오므로, JSON이면 풀어서 메시지를 읽게 합니다.
    const failed = error.response?.data;
    if (failed instanceof Blob && failed.type.includes('json')) {
      try {
        error.response.data = JSON.parse(await failed.text());
      } catch {
        // 읽지 못하면 그대로 둡니다.
      }
    }
    const status = error.response?.status;
    const code = error.response?.data?.error?.code;

    // 토큰 만료·무효(퇴사 처리, 비밀번호 변경 등): 저장된 로그인 정보를 지우고 로그인 화면으로
    if (status === 401 && !isAuthRequest(error.config)) {
      // 시연 중이었다면 시간이 끝났거나 끝내기를 누른 것이라, 다른 안내를 보여 줍니다.
      const wasDemo = !!localStorage.getItem(DEMO_KEY);
      localStorage.removeItem(TOKEN_KEY);
      localStorage.removeItem(USER_KEY);
      localStorage.removeItem(DEMO_KEY);
      localStorage.removeItem(GUIDE_KEY);
      if (window.location.pathname !== '/login') {
        const reason = wasDemo ? 'demo-ended' : code === 'TOKEN_REVOKED' ? 'revoked' : 'expired';
        window.location.assign(`/login?reason=${reason}`);
      }
    }

    // 첫 로그인 비밀번호 변경 전에는 다른 API를 쓸 수 없습니다.
    if (status === 403 && code === 'PASSWORD_CHANGE_REQUIRED' && window.location.pathname !== '/me/password') {
      window.location.assign('/me/password');
    }

    return Promise.reject(error);
  },
);

/** 공통 응답에서 data만 꺼냅니다. 실패하면 axios 에러를 그대로 던집니다. */
export const unwrap = (request) => request.then((res) => res.data.data);

export default instance;
