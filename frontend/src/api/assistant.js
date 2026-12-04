import api, { unwrap } from './axios';

/** AI 비서. 기능이 꺼져 있으면 서버가 /api/v1/assistant/** 에 404를 돌려줍니다. */
export const assistantApi = {
  available: () => unwrap(api.get('/assistant/available')),
  // 서버가 한 질문에 최대 30초를 쓰므로, 기본 제한(10초)보다 길게 기다립니다.
  chat: (question, history) => unwrap(api.post('/assistant/chat', { question, history }, { timeout: 40000 })),
  feedback: (requestId, reason) => unwrap(api.post('/assistant/feedback', { requestId, reason })),
};
