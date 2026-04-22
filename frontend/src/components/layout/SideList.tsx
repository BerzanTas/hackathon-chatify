import { useMemo } from 'react';
import { NavLink, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Plus, Hash, User } from 'lucide-react';
import { conversationsApi } from '@/api/endpoints/conversations';
import { qk } from '@/api/queryKeys';
import { Accordion, AccordionContent, AccordionItem, AccordionTrigger } from '@/components/ui/accordion';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { EmptyState } from '@/components/common/EmptyState';
import { CreateRoomDialog } from '@/features/rooms/CreateRoomDialog';
import { InvitationsInbox } from '@/features/rooms/InvitationsInbox';
import { PresenceDot } from '@/features/presence/PresenceDot';
import { usePresenceStore } from '@/stores/presenceStore';
import { usePresenceStream } from '@/ws/usePresenceStream';
import type { ConversationSummary } from '@/types/api';
import { cn } from '@/lib/cn';

function Row({ item, active }: { item: ConversationSummary; active: boolean }) {
  const presenceMap = usePresenceStore((s) => s.map);
  const isDm = item.type === 'PERSONAL';
  const dmPresence = isDm && item.otherUserId ? presenceMap[item.otherUserId] : undefined;

  return (
    <NavLink
      to={`/app/c/${item.id}`}
      className={({ isActive }) =>
        cn(
          'flex items-center gap-2 rounded-md px-2 py-1.5 text-sm hover:bg-accent',
          (isActive || active) && 'bg-accent font-medium',
        )
      }
    >
      {isDm ? <User className="h-4 w-4 text-muted-foreground" /> : <Hash className="h-4 w-4 text-muted-foreground" />}
      <span className="flex-1 truncate">{item.displayName}</span>
      {isDm && <PresenceDot state={dmPresence?.state ?? 'OFFLINE'} />}
      {item.unreadCount > 0 && (
        <Badge variant="destructive" className="h-5 px-1.5 text-[10px]">{item.unreadCount}</Badge>
      )}
    </NavLink>
  );
}

export function SideList() {
  const { conversationId } = useParams();
  const q = useQuery({ queryKey: qk.myConversations(), queryFn: conversationsApi.listMine });

  const { rooms, dms } = useMemo(() => {
    const data = q.data ?? [];
    return {
      rooms: data.filter((c) => c.type === 'ROOM'),
      dms: data.filter((c) => c.type === 'PERSONAL'),
    };
  }, [q.data]);

  const dmUserIds = useMemo(
    () => dms.map((d) => d.otherUserId).filter((id): id is string => !!id),
    [dms],
  );
  usePresenceStream(dmUserIds);

  return (
    <aside className="flex w-64 shrink-0 flex-col border-r bg-card">
      <div className="flex items-center justify-between px-3 py-2">
        <span className="text-sm font-semibold">Chats</span>
        <CreateRoomDialog
          trigger={
            <Button size="icon" variant="ghost" aria-label="Create room">
              <Plus className="h-4 w-4" />
            </Button>
          }
        />
      </div>
      <InvitationsInbox />
      <div className="flex-1 overflow-auto px-2 pb-4">
        <Accordion type="multiple" defaultValue={['rooms', 'dms']}>
          <AccordionItem value="rooms" className="border-b-0">
            <AccordionTrigger className="px-1 text-xs font-semibold uppercase text-muted-foreground">
              Rooms ({rooms.length})
            </AccordionTrigger>
            <AccordionContent>
              {rooms.length === 0 ? (
                <p className="px-2 text-xs text-muted-foreground">Join or create a room to start.</p>
              ) : (
                <div className="flex flex-col gap-0.5">
                  {rooms.map((r) => (
                    <Row key={r.id} item={r} active={r.id === conversationId} />
                  ))}
                </div>
              )}
            </AccordionContent>
          </AccordionItem>
          <AccordionItem value="dms" className="border-b-0">
            <AccordionTrigger className="px-1 text-xs font-semibold uppercase text-muted-foreground">
              Direct messages ({dms.length})
            </AccordionTrigger>
            <AccordionContent>
              {dms.length === 0 ? (
                <p className="px-2 text-xs text-muted-foreground">Open a DM from your contacts list.</p>
              ) : (
                <div className="flex flex-col gap-0.5">
                  {dms.map((d) => (
                    <Row key={d.id} item={d} active={d.id === conversationId} />
                  ))}
                </div>
              )}
            </AccordionContent>
          </AccordionItem>
        </Accordion>
        {q.isLoading && <EmptyState title="Loading…" className="p-4" />}
      </div>
    </aside>
  );
}
