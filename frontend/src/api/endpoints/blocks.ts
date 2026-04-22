import { http } from '@/api/http';
import type { BlockResponse, UUID } from '@/types/api';

export const blocksApi = {
  block: (userId: UUID) => http.post<BlockResponse>(`/blocks/${userId}`).then((r) => r.data),
  unblock: (userId: UUID) => http.delete<void>(`/blocks/${userId}`).then((r) => r.data),
  list: () => http.get<BlockResponse[]>('/blocks').then((r) => r.data),
};
