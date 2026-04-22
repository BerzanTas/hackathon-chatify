import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Settings, UserPlus } from 'lucide-react';
import { roomsApi } from '@/api/endpoints/rooms';
import { qk } from '@/api/queryKeys';
import { Avatar } from '@/components/common/Avatar';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { PresenceDot } from '@/features/presence/PresenceDot';
import { usePresenceStream } from '@/ws/usePresenceStream';
import { usePresenceStore } from '@/stores/presenceStore';
import type { ConversationView } from '@/types/api';

export function MembersPanel({ conv, onManage }: { conv: ConversationView; onManage?: () => void }) {
  const isRoom = conv.type === 'ROOM';
  const members = useQuery({
    queryKey: qk.conversationMembers(conv.id),
    queryFn: async () => (isRoom ? roomsApi.members(conv.id) : []),
    enabled: isRoom,
  });

  const userIds = useMemo(() => (members.data ?? []).map((m) => m.userId), [members.data]);
  usePresenceStream(userIds);
  const pmap = usePresenceStore((s) => s.map);

  if (!isRoom) {
    return (
      <aside className="hidden w-72 shrink-0 flex-col border-l bg-card p-4 lg:flex">
        <h2 className="text-sm font-semibold">Direct message</h2>
        <div className="mt-3 flex items-center gap-2">
          <Avatar username={conv.dm?.otherUsername ?? '?'} />
          <div>
            <p className="text-sm font-medium">@{conv.dm?.otherUsername}</p>
            {conv.dm?.otherUserId && pmap[conv.dm.otherUserId] && (
              <PresenceDot state={pmap[conv.dm.otherUserId].state} withLabel />
            )}
          </div>
        </div>
      </aside>
    );
  }

  const ownerAdmin = (members.data ?? []).filter((m) => m.role === 'OWNER' || m.role === 'ADMIN');
  const plain = (members.data ?? []).filter((m) => m.role === 'MEMBER');

  return (
    <aside className="hidden w-72 shrink-0 flex-col border-l bg-card lg:flex">
      <div className="flex items-center justify-between border-b px-4 py-3">
        <div className="min-w-0">
          <h2 className="truncate text-sm font-semibold">Room info</h2>
          <p className="text-xs text-muted-foreground">
            {conv.room?.visibility === 'PUBLIC' ? 'Public' : 'Private'} · {conv.memberCount} members
          </p>
        </div>
        {(conv.myRole === 'OWNER' || conv.myRole === 'ADMIN') && onManage && (
          <Button variant="outline" size="sm" onClick={onManage}>
            <Settings className="mr-2 h-3.5 w-3.5" />
            Manage
          </Button>
        )}
      </div>

      <div className="flex-1 overflow-auto p-3">
        {conv.room?.description && (
          <p className="mb-3 rounded-md bg-muted/50 p-2 text-xs text-muted-foreground">
            {conv.room.description}
          </p>
        )}
        <div className="mb-2 flex items-center justify-between">
          <span className="text-xs font-semibold uppercase text-muted-foreground">Admins</span>
          <Badge variant="outline">{ownerAdmin.length}</Badge>
        </div>
        <ul className="mb-3 flex flex-col gap-1">
          {ownerAdmin.map((m) => (
            <li key={m.userId} className="flex items-center gap-2 rounded-md px-1 py-1">
              <Avatar username={m.username} size={24} />
              <span className="flex-1 truncate text-sm">{m.username}</span>
              <PresenceDot state={pmap[m.userId]?.state ?? 'OFFLINE'} />
              <Badge variant="secondary" className="text-[10px]">{m.role.toLowerCase()}</Badge>
            </li>
          ))}
        </ul>
        <div className="mb-2 flex items-center justify-between">
          <span className="text-xs font-semibold uppercase text-muted-foreground">Members</span>
          <Badge variant="outline">{plain.length}</Badge>
        </div>
        <ul className="flex flex-col gap-1">
          {plain.map((m) => (
            <li key={m.userId} className="flex items-center gap-2 rounded-md px-1 py-1">
              <Avatar username={m.username} size={24} />
              <span className="flex-1 truncate text-sm">{m.username}</span>
              <PresenceDot state={pmap[m.userId]?.state ?? 'OFFLINE'} />
            </li>
          ))}
        </ul>
      </div>

      {conv.room?.visibility === 'PRIVATE' && (conv.myRole !== 'OWNER' && conv.myRole !== 'ADMIN') && null}
      {conv.room?.visibility === 'PRIVATE' && (conv.myRole === 'OWNER' || conv.myRole === 'ADMIN' || true) && (
        <div className="border-t p-3">
          <Button variant="outline" size="sm" className="w-full" onClick={onManage}>
            <UserPlus className="mr-2 h-3.5 w-3.5" /> Invite user
          </Button>
        </div>
      )}
    </aside>
  );
}
