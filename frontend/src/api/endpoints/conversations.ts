import { http } from '@/api/http';
import type {
  ConversationSummary,
  ConversationView,
  MarkReadResponse,
  UUID,
} from '@/types/api';

export const conversationsApi = {
  get: (id: UUID) => http.get<ConversationView>(`/conversations/${id}`).then((r) => r.data),
  listMine: () =>
    http.get<ConversationSummary[]>('/users/me/conversations').then((r) => r.data),
  markRead: (id: UUID, messageId?: UUID) =>
    http
      .post<MarkReadResponse>(`/conversations/${id}/read`, messageId ? { messageId } : {})
      .then((r) => r.data),
  dm: (username: string) =>
    http.post<ConversationView>(`/dm/${encodeURIComponent(username)}`).then((r) => r.data),
};
