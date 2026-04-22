import { useEffect, useMemo, useRef } from 'react';
import { Virtuoso, type VirtuosoHandle } from 'react-virtuoso';
import { useQueryClient } from '@tanstack/react-query';
import { useMessageHistory } from '@/features/messages/useMessageHistory';
import { MessageItem } from '@/features/messages/MessageItem';
import { useConversationStream } from '@/ws/useConversationStream';
import { conversationsApi } from '@/api/endpoints/conversations';
import { qk } from '@/api/queryKeys';
import type { ConversationView, MessageResponse, UUID } from '@/types/api';

export function MessageList({ conv }: { conv: ConversationView }) {
  const history = useMessageHistory(conv.id);
  const qc = useQueryClient();
  const ref = useRef<VirtuosoHandle>(null);
  const stickRef = useRef(true);
  const lastSeenIdRef = useRef<UUID | undefined>(undefined);

  const flat: MessageResponse[] = useMemo(() => {
    if (!history.data) return [];
    // Pages are newest-first from API; concat + reverse to render oldest→newest.
    return history.data.pages.flatMap((p) => p).slice().reverse();
  }, [history.data]);

  useEffect(() => {
    if (flat.length > 0) {
      lastSeenIdRef.current = flat[flat.length - 1]?.id;
    }
  }, [flat.length]);

  useConversationStream(conv.id, { lastSeenIdRef });

  // Mark read on initial load and when new messages arrive while stuck-to-bottom.
  useEffect(() => {
    if (flat.length === 0) return;
    if (!stickRef.current) return;
    const latestId = flat[flat.length - 1]?.id;
    if (!latestId) return;
    conversationsApi
      .markRead(conv.id, latestId)
      .then(() => qc.invalidateQueries({ queryKey: qk.myConversations() }))
      .catch(() => {});
  }, [flat.length, conv.id, qc]);

  return (
    <Virtuoso
      ref={ref}
      data={flat}
      followOutput={(atBottom) => (atBottom ? 'smooth' : false)}
      atBottomStateChange={(atBottom) => {
        stickRef.current = atBottom;
      }}
      startReached={() => {
        if (history.hasNextPage && !history.isFetchingNextPage) void history.fetchNextPage();
      }}
      initialTopMostItemIndex={Math.max(0, flat.length - 1)}
      className="flex-1"
      itemContent={(_idx, m) => (
        <div className="px-4">
          <MessageItem msg={m} myRole={conv.myRole} conversationType={conv.type} />
        </div>
      )}
      components={{
        Header: () => (
          <div className="p-3 text-center text-xs text-muted-foreground">
            {history.isFetchingNextPage
              ? 'Loading older messages…'
              : history.hasNextPage
                ? 'Scroll up for more'
                : '— beginning of conversation —'}
          </div>
        ),
      }}
    />
  );
}
