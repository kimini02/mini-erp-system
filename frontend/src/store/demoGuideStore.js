import { create } from 'zustand';
import { GUIDE_KEY } from '@/api/axios';

const read = () => {
  try {
    return JSON.parse(localStorage.getItem(GUIDE_KEY)) || {};
  } catch {
    return {};
  }
};

const save = (state) =>
  localStorage.setItem(GUIDE_KEY, JSON.stringify({ step: state.step, collapsed: state.collapsed }));

/** 시연 안내 카드의 현재 단계와 접힘 상태. 새로고침해도 이어집니다. */
export const useDemoGuide = create((set, get) => ({
  step: read().step ?? 0,
  collapsed: read().collapsed ?? false,
  note: '',
  go: (step, note = '') => {
    set({ step, note });
    save(get());
  },
  toggle: () => {
    set({ collapsed: !get().collapsed });
    save(get());
  },
  reset: () => {
    set({ step: 0, collapsed: false, note: '' });
    save(get());
  },
}));
