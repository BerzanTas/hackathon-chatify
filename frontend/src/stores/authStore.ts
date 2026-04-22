import { create } from 'zustand';
import type { AuthUser } from '@/types/api';

interface AuthState {
  accessToken: string | null;
  user: AuthUser | null;
  bootstrapped: boolean;
  setAuth(token: string, user: AuthUser): void;
  clearAuth(): void;
  setBootstrapped(v: boolean): void;
}

export const useAuthStore = create<AuthState>((set) => ({
  accessToken: null,
  user: null,
  bootstrapped: false,
  setAuth: (accessToken, user) => set({ accessToken, user }),
  clearAuth: () => set({ accessToken: null, user: null }),
  setBootstrapped: (bootstrapped) => set({ bootstrapped }),
}));

export const getAccessToken = () => useAuthStore.getState().accessToken;
