import { useRef, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { Paperclip, Send, Smile, X } from 'lucide-react';
import EmojiPickerLib, { EmojiStyle } from 'emoji-picker-react';
import { messagesApi } from '@/api/endpoints/messages';
import { parseAxiosError } from '@/api/errors';
import { qk } from '@/api/queryKeys';
import { Button } from '@/components/ui/button';
import { Textarea } from '@/components/ui/textarea';
import { useUiStore } from '@/stores/uiStore';
import { FILE_MAX_BYTES, IMAGE_MAX_BYTES, MESSAGE_MAX_BYTES } from '@/lib/validators';
import { utf8ByteLength } from '@/lib/utf8Bytes';
import type { ConversationView, MessageResponse } from '@/types/api';
import { cn } from '@/lib/cn';

export function Composer({ conv, disabledReason }: { conv: ConversationView; disabledReason?: string }) {
  const qc = useQueryClient();
  const reply = useUiStore((s) => s.replyDrafts[conv.id]);
  const clearReply = useUiStore((s) => s.setReplyDraft);
  const [value, setValue] = useState('');
  const [files, setFiles] = useState<File[]>([]);
  const [attComment, setAttComment] = useState('');
  const [showEmoji, setShowEmoji] = useState(false);
  const taRef = useRef<HTMLTextAreaElement>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);

  const send = useMutation({
    mutationFn: async () => {
      if (files.length > 0) {
        return messagesApi.sendMultipart(conv.id, {
          content: value || undefined,
          replyToId: reply?.id,
          comment: attComment || undefined,
          files,
        });
      }
      return messagesApi.sendText(conv.id, { content: value, replyToId: reply?.id });
    },
    onSuccess: (msg: MessageResponse) => {
      setValue('');
      setFiles([]);
      setAttComment('');
      clearReply(conv.id, undefined);
      // Optimistic: the WS CREATED envelope will also land; guard against dupes handled there.
      qc.setQueryData<import('@tanstack/react-query').InfiniteData<MessageResponse[]> | undefined>(
        qk.conversationMessages(conv.id),
        (old) => {
          if (!old) return old;
          const first = old.pages[0] ?? [];
          if (first.some((m) => m.id === msg.id)) return old;
          const newPages = [...old.pages];
          newPages[0] = [msg, ...first];
          return { ...old, pages: newPages };
        },
      );
      qc.invalidateQueries({ queryKey: qk.myConversations() });
    },
    onError: (err) => {
      const api = parseAxiosError(err);
      if (api.status === 429) {
        toast.error(`Slow down — retry in ${api.retryAfterSeconds ?? '?'}s`);
      } else {
        toast.error(api.message || 'Failed to send');
      }
    },
  });

  const overByBytes = utf8ByteLength(value) > MESSAGE_MAX_BYTES;
  const canSend =
    !disabledReason &&
    !overByBytes &&
    (value.trim().length > 0 || files.length > 0) &&
    !send.isPending;

  function appendFiles(list: FileList | File[]) {
    const incoming = Array.from(list);
    const accepted: File[] = [];
    for (const f of incoming) {
      const isImage = f.type.startsWith('image/');
      const limit = isImage ? IMAGE_MAX_BYTES : FILE_MAX_BYTES;
      if (f.size > limit) {
        toast.error(`${f.name} exceeds ${isImage ? '3 MB' : '20 MB'} limit.`);
        continue;
      }
      accepted.push(f);
    }
    if (accepted.length > 0) setFiles((prev) => [...prev, ...accepted]);
  }

  function onPaste(e: React.ClipboardEvent<HTMLTextAreaElement>) {
    const items = e.clipboardData?.files;
    if (items && items.length > 0) {
      e.preventDefault();
      appendFiles(items);
    }
  }

  return (
    <div className="border-t bg-card p-2">
      {reply && (
        <div className="mb-1 flex items-center justify-between rounded-md border-l-4 border-primary bg-muted/50 px-2 py-1 text-xs">
          <div className="min-w-0">
            <span className="font-medium">Replying to {reply.senderUsername}:</span>{' '}
            <span className="text-muted-foreground">{reply.content?.slice(0, 80) ?? '[deleted]'}</span>
          </div>
          <Button
            size="icon"
            variant="ghost"
            aria-label="Cancel reply"
            onClick={() => clearReply(conv.id, undefined)}
          >
            <X className="h-3.5 w-3.5" />
          </Button>
        </div>
      )}
      {files.length > 0 && (
        <div className="mb-1 flex flex-wrap items-center gap-2 rounded-md bg-muted/50 px-2 py-1">
          {files.map((f, i) => (
            <span key={i} className="flex items-center gap-1 rounded bg-background px-2 py-0.5 text-xs">
              {f.name}
              <button
                type="button"
                onClick={() => setFiles((prev) => prev.filter((_, j) => j !== i))}
                aria-label={`Remove ${f.name}`}
              >
                <X className="h-3 w-3" />
              </button>
            </span>
          ))}
          <input
            className="ml-auto h-7 flex-1 min-w-[12rem] rounded border bg-background px-2 text-xs"
            placeholder="Optional comment for attachments"
            value={attComment}
            onChange={(e) => setAttComment(e.target.value)}
          />
        </div>
      )}
      <div className="flex items-end gap-2">
        <div className="relative">
          <Button size="icon" variant="ghost" aria-label="Emoji" onClick={() => setShowEmoji((v) => !v)}>
            <Smile className="h-4 w-4" />
          </Button>
          {showEmoji && (
            <div className="absolute bottom-full left-0 z-30 mb-2">
              <EmojiPickerLib
                onEmojiClick={(ev) => {
                  setValue((v) => v + ev.emoji);
                  taRef.current?.focus();
                }}
                emojiStyle={EmojiStyle.NATIVE}
                width={320}
                height={360}
              />
            </div>
          )}
        </div>
        <Button size="icon" variant="ghost" aria-label="Attach" onClick={() => fileInputRef.current?.click()}>
          <Paperclip className="h-4 w-4" />
        </Button>
        <input
          ref={fileInputRef}
          type="file"
          multiple
          className="hidden"
          onChange={(e) => {
            if (e.target.files) appendFiles(e.target.files);
            e.target.value = '';
          }}
        />
        <Textarea
          ref={taRef}
          value={value}
          onChange={(e) => setValue(e.target.value)}
          onPaste={onPaste}
          placeholder={disabledReason ?? 'Message'}
          disabled={!!disabledReason}
          rows={1}
          className={cn('flex-1 resize-none min-h-[40px] max-h-40', overByBytes && 'ring-2 ring-destructive')}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && !e.shiftKey) {
              e.preventDefault();
              if (canSend) send.mutate();
            }
          }}
        />
        <Button size="icon" disabled={!canSend} onClick={() => send.mutate()} aria-label="Send">
          <Send className="h-4 w-4" />
        </Button>
      </div>
      {disabledReason && <p className="mt-1 text-xs text-destructive">{disabledReason}</p>}
      {overByBytes && <p className="mt-1 text-xs text-destructive">Message exceeds the 3 KB limit.</p>}
    </div>
  );
}
