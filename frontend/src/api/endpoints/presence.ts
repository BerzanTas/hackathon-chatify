import { http } from '@/api/http';
import type { UUID } from '@/types/api';
import type { PresenceEvent } from '@/types/ws';

export const presenceApi = {
  snapshot: (userIds: UUID[]) =>
    http
      .get<PresenceEvent[]>('/presence', {
        params: { userIds: userIds.join(',') },
      })
      .then((r) => r.data),
};
