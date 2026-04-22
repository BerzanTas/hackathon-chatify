import { http } from '@/api/http';
import type { AuthResponse, AuthUser, SessionResponse } from '@/types/api';

export const authApi = {
  register: (body: { email: string; username: string; password: string }) =>
    http.post<AuthResponse>('/auth/register', body, { _skipAuthRefresh: true }).then((r) => r.data),
  login: (body: { identifier: string; password: string }) =>
    http.post<AuthResponse>('/auth/login', body, { _skipAuthRefresh: true }).then((r) => r.data),
  refresh: () => http.post<AuthResponse>('/auth/refresh').then((r) => r.data),
  logout: () => http.post<void>('/auth/logout').then((r) => r.data),

  getMe: () => http.get<AuthUser>('/users/me').then((r) => r.data),
  deleteMyAccount: () => http.delete<void>('/users/me').then((r) => r.data),

  changePassword: (body: { currentPassword: string; newPassword: string }) =>
    http.post<void>('/auth/password/change', body).then((r) => r.data),
  requestReset: (body: { email: string }) =>
    http.post<void>('/auth/password/reset-request', body).then((r) => r.data),
  confirmReset: (body: { token: string; newPassword: string }) =>
    http.post<void>('/auth/password/reset-confirm', body).then((r) => r.data),

  listSessions: () => http.get<SessionResponse[]>('/auth/sessions').then((r) => r.data),
  revokeSession: (id: string) => http.delete<void>(`/auth/sessions/${id}`).then((r) => r.data),
};
