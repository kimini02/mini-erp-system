import api, { unwrap } from './axios';

/** 로그인 화면의 "시연 해보기". 기능이 꺼져 있으면 서버가 404를 돌려줍니다. */
export const demoApi = {
  available: () => unwrap(api.get('/demo/available')),
  start: () => unwrap(api.post('/demo/start')),
  switchRole: (role) => unwrap(api.post('/demo/switch', { role })),
  end: () => unwrap(api.post('/demo/end')),
  status: () => unwrap(api.get('/demo/status')),
};
