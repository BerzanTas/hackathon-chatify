import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { toast } from 'sonner';
import { MessageSquare, UserMinus, UserPlus } from 'lucide-react';
import { friendshipsApi } from '@/api/endpoints/friendships';
import { blocksApi } from '@/api/endpoints/blocks';
import { conversationsApi } from '@/api/endpoints/conversations';
import { parseAxiosError } from '@/api/errors';
import { qk } from '@/api/queryKeys';
import { Avatar } from '@/components/common/Avatar';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { EmptyState } from '@/components/common/EmptyState';
import { AddFriendDialog } from '@/features/friendships/AddFriendDialog';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { PresenceDot } from '@/features/presence/PresenceDot';
import { usePresenceStore } from '@/stores/presenceStore';
import { usePresenceStream } from '@/ws/usePresenceStream';

export default function ContactsPage() {
  const qc = useQueryClient();
  const navigate = useNavigate();

  const accepted = useQuery({ queryKey: qk.friendships('accepted'), queryFn: friendshipsApi.listAccepted });
  const pending = useQuery({ queryKey: qk.friendships('pending'), queryFn: friendshipsApi.listPending });
  const outgoing = useQuery({ queryKey: qk.friendships('outgoing'), queryFn: friendshipsApi.listOutgoing });
  const blocks = useQuery({ queryKey: qk.blocks(), queryFn: blocksApi.list });

  const ids = (accepted.data ?? []).map((f) => f.otherUserId);
  usePresenceStream(ids);
  const pmap = usePresenceStore((s) => s.map);

  const accept = useMutation({
    mutationFn: (userId: string) => friendshipsApi.accept(userId),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: qk.friendships('accepted') });
      qc.invalidateQueries({ queryKey: qk.friendships('pending') });
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });
  const remove = useMutation({
    mutationFn: (userId: string) => friendshipsApi.remove(userId),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: qk.friendships('accepted') });
      qc.invalidateQueries({ queryKey: qk.friendships('pending') });
      qc.invalidateQueries({ queryKey: qk.friendships('outgoing') });
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });
  const block = useMutation({
    mutationFn: (userId: string) => blocksApi.block(userId),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: qk.blocks() });
      qc.invalidateQueries({ queryKey: qk.friendships('accepted') });
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });
  const unblock = useMutation({
    mutationFn: (userId: string) => blocksApi.unblock(userId),
    onSuccess: () => qc.invalidateQueries({ queryKey: qk.blocks() }),
    onError: (err) => toast.error(parseAxiosError(err).message),
  });
  const openDm = useMutation({
    mutationFn: (username: string) => conversationsApi.dm(username),
    onSuccess: (conv) => {
      qc.invalidateQueries({ queryKey: qk.myConversations() });
      navigate(`/app/c/${conv.id}`);
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  return (
    <div className="mx-auto flex max-w-4xl flex-1 flex-col gap-4 p-6">
      <div className="flex items-center justify-between">
        <h1 className="text-2xl font-semibold">Contacts</h1>
        <AddFriendDialog
          trigger={
            <Button>
              <UserPlus className="mr-2 h-4 w-4" /> Add friend
            </Button>
          }
        />
      </div>
      <Tabs defaultValue="friends">
        <TabsList>
          <TabsTrigger value="friends">Friends {accepted.data && <Badge variant="secondary" className="ml-2">{accepted.data.length}</Badge>}</TabsTrigger>
          <TabsTrigger value="pending">Pending {pending.data && <Badge variant="secondary" className="ml-2">{pending.data.length}</Badge>}</TabsTrigger>
          <TabsTrigger value="outgoing">Sent {outgoing.data && <Badge variant="secondary" className="ml-2">{outgoing.data.length}</Badge>}</TabsTrigger>
          <TabsTrigger value="blocks">Blocked {blocks.data && <Badge variant="secondary" className="ml-2">{blocks.data.length}</Badge>}</TabsTrigger>
        </TabsList>

        <TabsContent value="friends">
          {accepted.data && accepted.data.length === 0 ? (
            <EmptyState title="No friends yet" description="Send a friend request by username to start DMing." />
          ) : (
            <ul className="divide-y rounded-md border">
              {accepted.data?.map((f) => (
                <li key={f.otherUserId} className="flex items-center gap-3 p-3 text-sm">
                  <Avatar username={f.otherUsername} />
                  <div className="flex-1">
                    <div className="flex items-center gap-2">
                      <span className="font-medium">{f.otherUsername}</span>
                      <PresenceDot state={pmap[f.otherUserId]?.state ?? 'OFFLINE'} />
                    </div>
                    {f.requestMessage && (
                      <p className="text-xs text-muted-foreground">&ldquo;{f.requestMessage}&rdquo;</p>
                    )}
                  </div>
                  <Button size="sm" variant="outline" onClick={() => openDm.mutate(f.otherUsername)}>
                    <MessageSquare className="mr-1 h-3.5 w-3.5" /> Message
                  </Button>
                  <Button size="sm" variant="ghost" onClick={() => remove.mutate(f.otherUserId)}>
                    Unfriend
                  </Button>
                  <Button size="sm" variant="destructive" onClick={() => block.mutate(f.otherUserId)}>
                    <UserMinus className="mr-1 h-3.5 w-3.5" /> Block
                  </Button>
                </li>
              ))}
            </ul>
          )}
        </TabsContent>

        <TabsContent value="pending">
          {pending.data && pending.data.length === 0 ? (
            <EmptyState title="No pending requests" />
          ) : (
            <ul className="divide-y rounded-md border">
              {pending.data?.map((f) => (
                <li key={f.otherUserId} className="flex items-center gap-3 p-3 text-sm">
                  <Avatar username={f.otherUsername} />
                  <div className="flex-1">
                    <span className="font-medium">{f.otherUsername}</span>
                    {f.requestMessage && <p className="text-xs text-muted-foreground">&ldquo;{f.requestMessage}&rdquo;</p>}
                  </div>
                  <Button size="sm" onClick={() => accept.mutate(f.otherUserId)}>Accept</Button>
                  <Button size="sm" variant="outline" onClick={() => remove.mutate(f.otherUserId)}>Decline</Button>
                </li>
              ))}
            </ul>
          )}
        </TabsContent>

        <TabsContent value="outgoing">
          {outgoing.data && outgoing.data.length === 0 ? (
            <EmptyState title="No outgoing requests" />
          ) : (
            <ul className="divide-y rounded-md border">
              {outgoing.data?.map((f) => (
                <li key={f.otherUserId} className="flex items-center gap-3 p-3 text-sm">
                  <Avatar username={f.otherUsername} />
                  <div className="flex-1">
                    <span className="font-medium">{f.otherUsername}</span>
                    {f.requestMessage && <p className="text-xs text-muted-foreground">&ldquo;{f.requestMessage}&rdquo;</p>}
                  </div>
                  <Button size="sm" variant="outline" onClick={() => remove.mutate(f.otherUserId)}>Cancel</Button>
                </li>
              ))}
            </ul>
          )}
        </TabsContent>

        <TabsContent value="blocks">
          {blocks.data && blocks.data.length === 0 ? (
            <EmptyState title="No blocked users" />
          ) : (
            <ul className="divide-y rounded-md border">
              {blocks.data?.map((b) => (
                <li key={b.blockedUserId} className="flex items-center gap-3 p-3 text-sm">
                  <Avatar username={b.blockedUsername} />
                  <span className="flex-1 font-medium">{b.blockedUsername}</span>
                  <Button size="sm" variant="outline" onClick={() => unblock.mutate(b.blockedUserId)}>Unblock</Button>
                </li>
              ))}
            </ul>
          )}
        </TabsContent>
      </Tabs>
    </div>
  );
}
