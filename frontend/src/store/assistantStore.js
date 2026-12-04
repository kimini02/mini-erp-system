import { create } from 'zustand';
import { assistantApi } from '@/api/assistant';

/**
 * AI 비서를 쓸 수 있는지. available: null(아직 모름) | true | false(서버에서 꺼 둠 → 메뉴 숨김)
 * 연결 오류처럼 알 수 없는 실패는 null로 두고 error에 남겨, 다음에 다시 묻습니다.
 */
export const useAssistantStore = create((set, get) => ({
  available: null,
  checking: false,
  error: null,

  check: async () => {
    if (get().checking || get().available !== null) return;
    set({ checking: true, error: null });
    try {
      await assistantApi.available();
      set({ available: true, checking: false });
    } catch (error) {
      if (error?.response?.status === 404) set({ available: false, checking: false });
      else set({ error, checking: false });
    }
  },

  turnOff: () => set({ available: false }),
}));
