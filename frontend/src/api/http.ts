import axios, { AxiosError, type AxiosInstance, type InternalAxiosRequestConfig } from 'axios';
import { queryClient } from '@/api/queryClient';
import { qk } from '@/api/queryKeys';
import { useAuthStore } from '@/stores/authStore';
import { usePresenceStore } from '@/stores/presenceStore';
import { deactivateStomp } from '@/ws/stompClient';
import { stopHeartbeat } from '@/ws/heartbeat';
import type { AuthResponse } from '@/types/api';

declare module 'axios' {
  // eslint-disable-next-line @typescript-eslint/no-unused-vars
  export interface AxiosRequestConfig<D = any> {
    _retried?: boolean;
    _skipAuthRefresh?: boolean;
  }
  export interface InternalAxiosRequestConfig {
    _retried?: boolean;
    _skipAuthRefresh?: boolean;
  }
}

export const http: AxiosInstance = axios.create({
  baseURL: '',
  withCredentials: true,
  headers: { 'Content-Type': 'application/json' },
});

http.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  const token = useAuthStore.getState().accessToken;
  if (token && !config.headers.Authorization) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

let refreshInFlight: Promise<string | null> | null = null;

async function refreshOnce(): Promise<string | null> {
  if (!refreshInFlight) {
    refreshInFlight = axios
      .post<AuthResponse>('/auth/refresh', null, { withCredentials: true })
      .then((r) => {
        useAuthStore.getState().setAuth(r.data.accessToken, r.data.user);
        queryClient.setQueryData(qk.me(), r.data.user);
        return r.data.accessToken;
      })
      .catch(() => {
        // Token refresh failed — log the user out end-to-end: tear down the
        // STOMP connection (otherwise it reconnects in a loop with no valid
        // token) and clear the presence cache so a subsequent login does not
        // show the previous session's online/offline dots.
        stopHeartbeat();
        deactivateStomp();
        usePresenceStore.getState().reset();
        useAuthStore.getState().clearAuth();
        queryClient.removeQueries({ queryKey: qk.me() });
        return null;
      })
      .finally(() => {
        refreshInFlight = null;
      });
  }
  return refreshInFlight;
}

http.interceptors.response.use(
  (r) => r,
  async (err: AxiosError) => {
    const original = err.config as InternalAxiosRequestConfig | undefined;
    const status = err.response?.status;
    if (
      status === 401 &&
      original &&
      !original._retried &&
      !original._skipAuthRefresh &&
      !original.url?.includes('/auth/refresh') &&
      !original.url?.includes('/auth/login') &&
      !original.url?.includes('/auth/register')
    ) {
      original._retried = true;
      const next = await refreshOnce();
      if (next) {
        original.headers.Authorization = `Bearer ${next}`;
        return http.request(original);
      }
    }
    return Promise.reject(err);
  },
);

export async function bootstrapSession(): Promise<boolean> {
  const token = await refreshOnce();
  return !!token;
}
