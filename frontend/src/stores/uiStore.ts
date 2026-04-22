import { create } from 'zustand';
import type { UUID, MessageResponse } from '@/types/api';

interface UiState {
  activeConversationId: UUID | null;
  sideCollapsed: boolean;
  replyDrafts: Record<UUID, MessageResponse | undefined>;
  setActiveConversation(id: UUID | null): void;
  toggleSide(): void;
  setReplyDraft(convId: UUID, msg: MessageResponse | undefined): void;
}

export const useUiStore = create<UiState>((set) => ({
  activeConversationId: null,
  sideCollapsed: false,
  replyDrafts: {},
  setActiveConversation: (id) => set({ activeConversationId: id, sideCollapsed: !!id }),
  toggleSide: () => set((s) => ({ sideCollapsed: !s.sideCollapsed })),
  setReplyDraft: (convId, msg) =>
    set((s) => ({ replyDrafts: { ...s.replyDrafts, [convId]: msg } })),
}));
