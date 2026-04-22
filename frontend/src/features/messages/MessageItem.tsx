import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { Pencil, Reply, Trash2 } from 'lucide-react';
import { messagesApi } from '@/api/endpoints/messages';
import { parseAxiosError } from '@/api/errors';
import { qk } from '@/api/queryKeys';
import { Avatar } from '@/components/common/Avatar';
import { Button } from '@/components/ui/button';
import { Textarea } from '@/components/ui/textarea';
import { AttachmentRenderer } from '@/features/messages/AttachmentRenderer';
import { useAuthStore } from '@/stores/authStore';
import { useUiStore } from '@/stores/uiStore';
import { formatMessageTime } from '@/lib/datetime';
import { MESSAGE_MAX_BYTES } from '@/lib/validators';
import { utf8ByteLength } from '@/lib/utf8Bytes';
import type { MessageResponse, ParticipantRole } from '@/types/api';
import { cn } from '@/lib/cn';

export function MessageItem({
  msg,
  myRole,
  conversationType,
}: {
  msg: MessageResponse;
  myRole: ParticipantRole;
  conversationType: 'ROOM' | 'PERSONAL';
}) {
  const me = useAuthStore((s) => s.user);
  const setReply = useUiStore((s) => s.setReplyDraft);
  const qc = useQueryClient();
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState(msg.content ?? '');

  const mine = me?.id === msg.senderId;
  const canEdit = mine && !msg.deleted;
  const canDelete =
    !msg.deleted && (mine || (conversationType === 'ROOM' && (myRole === 'OWNER' || myRole === 'ADMIN')));

  const edit = useMutation({
    mutationFn: () => messagesApi.edit(msg.id, draft),
    onSuccess: (updated) => {
      setEditing(false);
      qc.setQueryData<import('@tanstack/react-query').InfiniteData<MessageResponse[]> | undefined>(
        qk.conversationMessages(msg.conversationId),
        (old) => {
          if (!old) return old;
          return {
            ...old,
            pages: old.pages.map((p) => p.map((m) => (m.id === updated.id ? updated : m))),
          };
        },
      );
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  const remove = useMutation({
    mutationFn: () => messagesApi.remove(msg.id),
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  if (msg.deleted) {
    return (
      <div className="group flex items-start gap-3 py-1">
        <Avatar username={msg.senderUsername} size={28} className="opacity-50" />
        <div className="flex-1 text-sm italic text-muted-foreground">[deleted]</div>
      </div>
    );
  }

  const editTooLong = utf8ByteLength(draft) > MESSAGE_MAX_BYTES;

  return (
    <div className="group flex items-start gap-3 py-1 hover:bg-muted/30">
      <Avatar username={msg.senderUsername} size={28} />
      <div className="min-w-0 flex-1">
        <div className="flex items-baseline gap-2">
          <span className="text-sm font-medium">{msg.senderUsername}</span>
          <span className="text-[11px] text-muted-foreground">{formatMessageTime(msg.createdAt)}</span>
          {msg.edited && <span className="text-[11px] text-muted-foreground">(edited)</span>}
        </div>
        {msg.replyTo && (
          <div className="mb-1 border-l-2 border-muted pl-2 text-xs text-muted-foreground">
            <span className="font-medium">{msg.replyTo.senderUsername}</span>:{' '}
            {msg.replyTo.deleted ? <span className="italic">[deleted]</span> : msg.replyTo.snippet}
          </div>
        )}
        {editing ? (
          <div className="flex flex-col gap-1">
            <Textarea
              value={draft}
              onChange={(e) => setDraft(e.target.value)}
              rows={2}
              onKeyDown={(e) => {
                if (e.key === 'Escape') setEditing(false);
                if (e.key === 'Enter' && !e.shiftKey) {
                  e.preventDefault();
                  if (!editTooLong && draft.trim().length > 0) edit.mutate();
                }
              }}
            />
            <div className="flex items-center gap-2 text-xs">
              <Button size="sm" variant="outline" onClick={() => setEditing(false)}>Cancel</Button>
              <Button
                size="sm"
                disabled={edit.isPending || editTooLong || draft.trim().length === 0}
                onClick={() => edit.mutate()}
              >
                Save
              </Button>
              {editTooLong && <span className="text-destructive">Message exceeds 3 KB.</span>}
            </div>
          </div>
        ) : (
          msg.content && <p className="whitespace-pre-wrap break-words text-sm">{msg.content}</p>
        )}
        {msg.attachments.length > 0 && (
          <div className="mt-1 flex flex-col gap-2">
            {msg.attachments.map((a) => (
              <AttachmentRenderer key={a.id} att={a} />
            ))}
          </div>
        )}
      </div>
      <div className={cn('flex items-start gap-1 opacity-0 transition-opacity group-hover:opacity-100')}>
        <Button size="icon" variant="ghost" aria-label="Reply" onClick={() => setReply(msg.conversationId, msg)}>
          <Reply className="h-3.5 w-3.5" />
        </Button>
        {canEdit && (
          <Button size="icon" variant="ghost" aria-label="Edit" onClick={() => setEditing(true)}>
            <Pencil className="h-3.5 w-3.5" />
          </Button>
        )}
        {canDelete && (
          <Button size="icon" variant="ghost" aria-label="Delete" onClick={() => remove.mutate()}>
            <Trash2 className="h-3.5 w-3.5" />
          </Button>
        )}
      </div>
    </div>
  );
}
