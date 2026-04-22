import type { UUID } from '@/types/api';

export const qk = {
  me: () => ['users', 'me'] as const,
  myConversations: () => ['conversations', 'mine'] as const,
  conversation: (id: UUID) => ['conversation', id] as const,
  conversationMessages: (id: UUID) => ['conversation', id, 'messages'] as const,
  conversationMembers: (id: UUID) => ['conversation', id, 'members'] as const,
  roomBans: (id: UUID) => ['room', id, 'bans'] as const,
  roomInvitations: (id: UUID) => ['room', id, 'invitations'] as const,
  myRooms: () => ['users', 'me', 'rooms'] as const,
  myInvitations: () => ['users', 'me', 'invitations'] as const,
  publicRooms: (q: string, page: number) => ['rooms', 'public', q, page] as const,
  friendships: (scope: 'accepted' | 'pending' | 'outgoing') => ['friendships', scope] as const,
  blocks: () => ['blocks'] as const,
  sessions: () => ['sessions'] as const,
};
