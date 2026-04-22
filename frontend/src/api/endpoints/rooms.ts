import { http } from '@/api/http';
import type {
  BanResponse,
  InvitationResponse,
  MemberResponse,
  ParticipantRole,
  RoomCatalogEntry,
  RoomResponse,
  RoomVisibility,
  UUID,
} from '@/types/api';

export const roomsApi = {
  create: (body: { name: string; description?: string; visibility: RoomVisibility }) =>
    http.post<RoomResponse>('/rooms', body).then((r) => r.data),

  listPublic: (params: { q?: string; page?: number; size?: number }) =>
    http.get<RoomCatalogEntry[]>('/rooms/public', { params }).then((r) => r.data),

  get: (id: UUID) => http.get<RoomResponse>(`/rooms/${id}`).then((r) => r.data),

  patch: (id: UUID, body: { description?: string; visibility?: RoomVisibility }) =>
    http.patch<RoomResponse>(`/rooms/${id}`, body).then((r) => r.data),

  remove: (id: UUID) => http.delete<void>(`/rooms/${id}`).then((r) => r.data),

  join: (id: UUID) => http.post<RoomResponse>(`/rooms/${id}/join`).then((r) => r.data),
  leave: (id: UUID) => http.post<void>(`/rooms/${id}/leave`).then((r) => r.data),

  members: (id: UUID) => http.get<MemberResponse[]>(`/rooms/${id}/members`).then((r) => r.data),
  setRole: (id: UUID, userId: UUID, role: ParticipantRole) =>
    http.put<void>(`/rooms/${id}/members/${userId}/role`, { role }).then((r) => r.data),
  banMember: (id: UUID, userId: UUID) =>
    http.delete<void>(`/rooms/${id}/members/${userId}`).then((r) => r.data),

  bans: (id: UUID) => http.get<BanResponse[]>(`/rooms/${id}/bans`).then((r) => r.data),
  unban: (id: UUID, userId: UUID) =>
    http.delete<void>(`/rooms/${id}/bans/${userId}`).then((r) => r.data),

  invite: (id: UUID, username: string) =>
    http.post<void>(`/rooms/${id}/invitations`, { username }).then((r) => r.data),
  pendingInvitations: (id: UUID) =>
    http.get<InvitationResponse[]>(`/rooms/${id}/invitations`).then((r) => r.data),
  cancelInvitation: (id: UUID, userId: UUID) =>
    http.delete<void>(`/rooms/${id}/invitations/${userId}`).then((r) => r.data),

  myRooms: () => http.get<RoomResponse[]>('/users/me/rooms').then((r) => r.data),
  myInvitations: () => http.get<InvitationResponse[]>('/users/me/invitations').then((r) => r.data),
};
