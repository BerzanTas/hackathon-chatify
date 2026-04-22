import { useEffect } from 'react';
import { useQueryClient, type InfiniteData } from '@tanstack/react-query';
import { qk } from '@/api/queryKeys';
import { messagesApi } from '@/api/endpoints/messages';
import { subscribe, ensureConnected, onConnectionChange } from '@/ws/stompClient';
import type { MessageResponse, UUID } from '@/types/api';
import type { WsMessageEnvelope } from '@/types/ws';

type Pages = InfiniteData<MessageResponse[]>;

function applyEnvelope(cache: Pages | undefined, env: WsMessageEnvelope): Pages | undefined {
  if (!cache) return cache;
  const msg = env.message;
  if (env.kind === 'CREATED') {
    const first = cache.pages[0] ?? [];
    if (first.some((m) => m.id === msg.id)) return cache;
    const newPages = [...cache.pages];
    newPages[0] = [msg, ...first];
    return { ...cache, pages: newPages };
  }
  const mapped = cache.pages.map((page) => page.map((m) => (m.id === msg.id ? msg : m)));
  return { ...cache, pages: mapped };
}

export function useConversationStream(conversationId: UUID | undefined, opts?: {
  lastSeenIdRef?: { current: UUID | undefined };
  onCreated?: (m: MessageResponse) => void;
}) {
  const qc = useQueryClient();

  useEffect(() => {
    if (!conversationId) return;
    ensureConnected();

    const dest = `/topic/conversation.${conversationId}`;
    const unsub = subscribe(dest, (body) => {
      try {
        const env = JSON.parse(body) as WsMessageEnvelope;
        qc.setQueryData<Pages>(qk.conversationMessages(conversationId), (old) => applyEnvelope(old, env));
        if (env.kind === 'CREATED') {
          if (opts?.lastSeenIdRef) opts.lastSeenIdRef.current = env.message.id;
          opts?.onCreated?.(env.message);
          qc.invalidateQueries({ queryKey: qk.myConversations() });
        }
      } catch {
        // ignore malformed frames
      }
    });

    const offConn = onConnectionChange(async (connected) => {
      if (!connected) return;
      const lastSeen = opts?.lastSeenIdRef?.current;
      if (!lastSeen) return;
      try {
        const missed = await messagesApi.history(conversationId, { since: lastSeen, size: 200 });
        if (missed.length === 0) return;
        qc.setQueryData<Pages>(qk.conversationMessages(conversationId), (old) => {
          if (!old) return old;
          const known = new Set(old.pages.flat().map((m) => m.id));
          const newest = missed.filter((m) => !known.has(m.id)).reverse();
          const newPages = [...old.pages];
          newPages[0] = [...newest, ...(newPages[0] ?? [])];
          return { ...old, pages: newPages };
        });
        const latest = missed[missed.length - 1];
        if (opts?.lastSeenIdRef && latest) opts.lastSeenIdRef.current = latest.id;
      } catch {
        // ignore
      }
    });

    return () => {
      unsub();
      offConn();
    };
  }, [conversationId, qc, opts]);
}
