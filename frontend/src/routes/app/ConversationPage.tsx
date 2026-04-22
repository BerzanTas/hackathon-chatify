import { useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { conversationsApi } from '@/api/endpoints/conversations';
import { friendshipsApi } from '@/api/endpoints/friendships';
import { blocksApi } from '@/api/endpoints/blocks';
import { qk } from '@/api/queryKeys';
import { EmptyState } from '@/components/common/EmptyState';
import { MembersPanel } from '@/components/layout/MembersPanel';
import { MessageList } from '@/features/messages/MessageList';
import { Composer } from '@/features/messages/Composer';
import { useUiStore } from '@/stores/uiStore';
import { ManageRoomDialog } from '@/features/rooms/ManageRoomDialog';

export default function ConversationPage() {
  const { conversationId = '' } = useParams();
  const setActive = useUiStore((s) => s.setActiveConversation);
  const [manageOpen, setManageOpen] = useState(false);
  const qc = useQueryClient();

  useEffect(() => {
    setActive(conversationId || null);
    return () => setActive(null);
  }, [conversationId, setActive]);

  const conv = useQuery({
    queryKey: qk.conversation(conversationId),
    queryFn: () => conversationsApi.get(conversationId),
    enabled: !!conversationId,
  });

  const accepted = useQuery({
    queryKey: qk.friendships('accepted'),
    queryFn: friendshipsApi.listAccepted,
    enabled: conv.data?.type === 'PERSONAL',
  });
  const blocks = useQuery({
    queryKey: qk.blocks(),
    queryFn: blocksApi.list,
    enabled: conv.data?.type === 'PERSONAL',
  });

  let disabled: string | undefined;
  if (conv.data?.type === 'PERSONAL' && conv.data.dm) {
    const otherId = conv.data.dm.otherUserId;
    const isFriend = accepted.data?.some((f) => f.otherUserId === otherId && f.status === 'ACCEPTED');
    const iBlocked = blocks.data?.some((b) => b.blockedUserId === otherId);
    if (iBlocked) disabled = 'You blocked this user. Unblock to resume messaging.';
    else if (accepted.isFetched && !isFriend) disabled = 'You can only message accepted friends.';
  }

  if (!conv.data) {
    return (
      <div className="flex flex-1 items-center justify-center">
        <EmptyState title={conv.isLoading ? 'Loading…' : 'Conversation not found'} />
      </div>
    );
  }

  return (
    <div className="flex flex-1 overflow-hidden">
      <section className="flex flex-1 flex-col">
        <header className="flex items-center justify-between border-b bg-card px-4 py-2 text-sm font-medium">
          <div>
            {conv.data.type === 'ROOM' ? <span>#{conv.data.room?.name}</span> : <span>@{conv.data.dm?.otherUsername}</span>}
            {conv.data.room?.description && <span className="ml-2 text-xs text-muted-foreground">— {conv.data.room.description}</span>}
          </div>
        </header>
        <div className="flex flex-1 flex-col overflow-hidden">
          <MessageList conv={conv.data} />
          <Composer conv={conv.data} disabledReason={disabled} />
        </div>
      </section>
      <MembersPanel conv={conv.data} onManage={() => setManageOpen(true)} />
      {conv.data.type === 'ROOM' && (
        <ManageRoomDialog
          conv={conv.data}
          open={manageOpen}
          onOpenChange={(open) => {
            setManageOpen(open);
            if (!open) qc.invalidateQueries({ queryKey: qk.conversationMembers(conv.data!.id) });
          }}
        />
      )}
    </div>
  );
}
