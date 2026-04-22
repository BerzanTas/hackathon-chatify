import { http } from '@/api/http';
import type { FriendshipResponse, UUID } from '@/types/api';

export const friendshipsApi = {
  request: (body: { username: string; message?: string }) =>
    http.post<FriendshipResponse>('/friendships', body).then((r) => r.data),
  accept: (userId: UUID) =>
    http.post<FriendshipResponse>(`/friendships/${userId}/accept`).then((r) => r.data),
  remove: (userId: UUID) =>
    http.delete<void>(`/friendships/${userId}`).then((r) => r.data),
  listAccepted: () => http.get<FriendshipResponse[]>('/friendships').then((r) => r.data),
  listPending: () => http.get<FriendshipResponse[]>('/friendships/pending').then((r) => r.data),
  listOutgoing: () => http.get<FriendshipResponse[]>('/friendships/outgoing').then((r) => r.data),
};
