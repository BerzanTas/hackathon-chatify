import { http } from '@/api/http';
import type { MessageResponse, UUID } from '@/types/api';

export interface SendTextPayload {
  content: string;
  replyToId?: UUID;
}

export interface SendMultipartPayload {
  content?: string;
  replyToId?: UUID;
  comment?: string;
  files: File[];
}

export const messagesApi = {
  sendText: (conversationId: UUID, body: SendTextPayload) =>
    http
      .post<MessageResponse>(`/conversations/${conversationId}/messages`, body)
      .then((r) => r.data),

  sendMultipart: (conversationId: UUID, body: SendMultipartPayload) => {
    const fd = new FormData();
    if (body.content) fd.append('content', body.content);
    if (body.replyToId) fd.append('replyToId', body.replyToId);
    if (body.comment) fd.append('comment', body.comment);
    for (const f of body.files) fd.append('file', f, f.name);
    return http
      .post<MessageResponse>(`/conversations/${conversationId}/messages`, fd, {
        headers: { 'Content-Type': 'multipart/form-data' },
      })
      .then((r) => r.data);
  },

  history: (conversationId: UUID, params: { before?: UUID; since?: UUID; size?: number }) =>
    http
      .get<MessageResponse[]>(`/conversations/${conversationId}/messages`, { params })
      .then((r) => r.data),

  edit: (messageId: UUID, content: string) =>
    http.patch<MessageResponse>(`/messages/${messageId}`, { content }).then((r) => r.data),

  remove: (messageId: UUID) =>
    http.delete<void>(`/messages/${messageId}`).then((r) => r.data),
};
