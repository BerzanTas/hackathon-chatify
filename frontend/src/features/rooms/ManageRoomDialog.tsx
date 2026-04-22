import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { toast } from 'sonner';
import { Shield, UserMinus, UserPlus, X } from 'lucide-react';
import { roomsApi } from '@/api/endpoints/rooms';
import { parseAxiosError } from '@/api/errors';
import { qk } from '@/api/queryKeys';
import { Avatar } from '@/components/common/Avatar';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogDescription,
} from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { ConfirmDialog } from '@/components/common/ConfirmDialog';
import { useAuthStore } from '@/stores/authStore';
import { formatSessionTime } from '@/lib/datetime';
import type { ConversationView, ParticipantRole, RoomVisibility } from '@/types/api';

export function ManageRoomDialog({
  conv,
  open,
  onOpenChange,
}: {
  conv: ConversationView;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const me = useAuthStore((s) => s.user);
  const qc = useQueryClient();
  const navigate = useNavigate();
  const roomId = conv.id;
  const isOwner = conv.myRole === 'OWNER';
  const isAdmin = isOwner || conv.myRole === 'ADMIN';

  const members = useQuery({ queryKey: qk.conversationMembers(roomId), queryFn: () => roomsApi.members(roomId), enabled: open });
  const bans = useQuery({ queryKey: qk.roomBans(roomId), queryFn: () => roomsApi.bans(roomId), enabled: open && isAdmin });
  const invites = useQuery({ queryKey: qk.roomInvitations(roomId), queryFn: () => roomsApi.pendingInvitations(roomId), enabled: open && isAdmin });

  const setRole = useMutation({
    mutationFn: ({ userId, role }: { userId: string; role: ParticipantRole }) => roomsApi.setRole(roomId, userId, role),
    onSuccess: () => qc.invalidateQueries({ queryKey: qk.conversationMembers(roomId) }),
    onError: (err) => toast.error(parseAxiosError(err).message),
  });
  const banMember = useMutation({
    mutationFn: (userId: string) => roomsApi.banMember(roomId, userId),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: qk.conversationMembers(roomId) });
      qc.invalidateQueries({ queryKey: qk.roomBans(roomId) });
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });
  const unban = useMutation({
    mutationFn: (userId: string) => roomsApi.unban(roomId, userId),
    onSuccess: () => qc.invalidateQueries({ queryKey: qk.roomBans(roomId) }),
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  const [inviteUsername, setInviteUsername] = useState('');
  const invite = useMutation({
    mutationFn: (username: string) => roomsApi.invite(roomId, username),
    onSuccess: () => {
      setInviteUsername('');
      qc.invalidateQueries({ queryKey: qk.roomInvitations(roomId) });
      toast.success('Invitation sent.');
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });
  const cancelInvite = useMutation({
    mutationFn: (userId: string) => roomsApi.cancelInvitation(roomId, userId),
    onSuccess: () => qc.invalidateQueries({ queryKey: qk.roomInvitations(roomId) }),
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  const [desc, setDesc] = useState<string | null>(null);
  const [vis, setVis] = useState<RoomVisibility | null>(null);
  const save = useMutation({
    mutationFn: () =>
      roomsApi.patch(roomId, {
        description: desc ?? undefined,
        visibility: vis ?? undefined,
      }),
    onSuccess: () => {
      toast.success('Room updated.');
      qc.invalidateQueries({ queryKey: qk.conversation(roomId) });
      qc.invalidateQueries({ queryKey: qk.myRooms() });
      qc.invalidateQueries({ queryKey: qk.myConversations() });
      setDesc(null);
      setVis(null);
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  const [confirmDelete, setConfirmDelete] = useState(false);
  const deleteRoom = useMutation({
    mutationFn: () => roomsApi.remove(roomId),
    onSuccess: () => {
      toast.success('Room deleted.');
      qc.invalidateQueries({ queryKey: qk.myRooms() });
      qc.invalidateQueries({ queryKey: qk.myConversations() });
      onOpenChange(false);
      navigate('/app', { replace: true });
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  return (
    <>
      <Dialog open={open} onOpenChange={onOpenChange}>
        <DialogContent className="max-w-3xl">
          <DialogHeader>
            <DialogTitle>Manage #{conv.room?.name}</DialogTitle>
            <DialogDescription>Moderation and settings for this room.</DialogDescription>
          </DialogHeader>
          <Tabs defaultValue="members">
            <TabsList>
              <TabsTrigger value="members">Members</TabsTrigger>
              <TabsTrigger value="admins">Admins</TabsTrigger>
              <TabsTrigger value="banned">Banned users</TabsTrigger>
              {conv.room?.visibility === 'PRIVATE' && <TabsTrigger value="invites">Invitations</TabsTrigger>}
              {(isOwner || isAdmin) && <TabsTrigger value="settings">Settings</TabsTrigger>}
            </TabsList>

            <TabsContent value="members" className="mt-3">
              <ul className="divide-y rounded-md border">
                {(members.data ?? []).map((m) => {
                  const isMeRow = me?.id === m.userId;
                  const canBan = isAdmin && !isMeRow && m.role !== 'OWNER' && (isOwner || m.role !== 'ADMIN');
                  const canPromote = isOwner && m.role === 'MEMBER' && !isMeRow;
                  const canDemote = m.role === 'ADMIN' && !isMeRow && (isOwner || isAdmin);
                  return (
                    <li key={m.userId} className="flex items-center gap-2 p-2 text-sm">
                      <Avatar username={m.username} size={28} />
                      <span className="flex-1 truncate">{m.username}</span>
                      <Badge variant={m.role === 'OWNER' ? 'default' : m.role === 'ADMIN' ? 'secondary' : 'outline'}>{m.role.toLowerCase()}</Badge>
                      <div className="flex items-center gap-1">
                        {canPromote && (
                          <Button size="sm" variant="outline" onClick={() => setRole.mutate({ userId: m.userId, role: 'ADMIN' })}>
                            Make admin
                          </Button>
                        )}
                        {canDemote && (
                          <Button size="sm" variant="outline" onClick={() => setRole.mutate({ userId: m.userId, role: 'MEMBER' })}>
                            Remove admin
                          </Button>
                        )}
                        {canBan && (
                          <Button size="sm" variant="destructive" onClick={() => banMember.mutate(m.userId)}>
                            <UserMinus className="mr-1 h-3.5 w-3.5" /> Ban
                          </Button>
                        )}
                      </div>
                    </li>
                  );
                })}
              </ul>
            </TabsContent>

            <TabsContent value="admins" className="mt-3">
              <ul className="divide-y rounded-md border">
                {(members.data ?? []).filter((m) => m.role === 'OWNER' || m.role === 'ADMIN').map((m) => (
                  <li key={m.userId} className="flex items-center gap-2 p-2 text-sm">
                    <Shield className="h-4 w-4 text-muted-foreground" />
                    <Avatar username={m.username} size={24} />
                    <span className="flex-1 truncate">{m.username}</span>
                    <Badge variant={m.role === 'OWNER' ? 'default' : 'secondary'}>{m.role.toLowerCase()}</Badge>
                    {m.role === 'ADMIN' && (isOwner || isAdmin) && (
                      <Button size="sm" variant="outline" onClick={() => setRole.mutate({ userId: m.userId, role: 'MEMBER' })}>
                        Remove admin
                      </Button>
                    )}
                  </li>
                ))}
              </ul>
            </TabsContent>

            <TabsContent value="banned" className="mt-3">
              {(bans.data ?? []).length === 0 ? (
                <p className="p-3 text-sm text-muted-foreground">No bans.</p>
              ) : (
                <ul className="divide-y rounded-md border">
                  {(bans.data ?? []).map((b) => (
                    <li key={b.userId} className="flex items-center gap-2 p-2 text-sm">
                      <Avatar username={b.username} size={24} />
                      <div className="flex-1">
                        <p className="font-medium">{b.username}</p>
                        <p className="text-xs text-muted-foreground">
                          banned by {b.bannedByUsername} · {formatSessionTime(b.createdAt)}
                        </p>
                      </div>
                      <Button size="sm" variant="outline" onClick={() => unban.mutate(b.userId)}>Unban</Button>
                    </li>
                  ))}
                </ul>
              )}
            </TabsContent>

            {conv.room?.visibility === 'PRIVATE' && (
              <TabsContent value="invites" className="mt-3 flex flex-col gap-3">
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    if (inviteUsername.trim()) invite.mutate(inviteUsername.trim());
                  }}
                  className="flex items-center gap-2"
                >
                  <Input
                    placeholder="Invite by username"
                    value={inviteUsername}
                    onChange={(e) => setInviteUsername(e.target.value)}
                  />
                  <Button type="submit" disabled={invite.isPending}>
                    <UserPlus className="mr-1 h-3.5 w-3.5" /> Send invite
                  </Button>
                </form>
                <ul className="divide-y rounded-md border">
                  {(invites.data ?? []).map((inv) => (
                    <li key={inv.userId} className="flex items-center gap-2 p-2 text-sm">
                      <Avatar username={inv.username} size={24} />
                      <span className="flex-1 truncate">{inv.username}</span>
                      <span className="text-xs text-muted-foreground">invited by {inv.invitedByUsername}</span>
                      {isAdmin && (
                        <Button size="sm" variant="ghost" aria-label="Cancel invitation" onClick={() => cancelInvite.mutate(inv.userId)}>
                          <X className="h-4 w-4" />
                        </Button>
                      )}
                    </li>
                  ))}
                </ul>
              </TabsContent>
            )}

            {(isOwner || isAdmin) && (
              <TabsContent value="settings" className="mt-3 flex flex-col gap-4">
                <div className="flex flex-col gap-1.5">
                  <Label>Name</Label>
                  <Input value={conv.room?.name ?? ''} disabled />
                  <p className="text-xs text-muted-foreground">Room name is immutable after creation.</p>
                </div>
                <div className="flex flex-col gap-1.5">
                  <Label htmlFor="desc">Description</Label>
                  <Textarea
                    id="desc"
                    defaultValue={conv.room?.description ?? ''}
                    onChange={(e) => setDesc(e.target.value)}
                    maxLength={2000}
                  />
                </div>
                <div className="flex flex-col gap-1.5">
                  <Label>Visibility</Label>
                  <div className="flex gap-4 text-sm">
                    <label className="flex items-center gap-2">
                      <input
                        type="radio"
                        name="vis"
                        defaultChecked={conv.room?.visibility === 'PUBLIC'}
                        onChange={() => setVis('PUBLIC')}
                      />
                      Public
                    </label>
                    <label className="flex items-center gap-2">
                      <input
                        type="radio"
                        name="vis"
                        defaultChecked={conv.room?.visibility === 'PRIVATE'}
                        onChange={() => setVis('PRIVATE')}
                      />
                      Private
                    </label>
                  </div>
                </div>
                <div className="flex items-center justify-between">
                  <Button onClick={() => save.mutate()} disabled={save.isPending || (desc === null && vis === null)}>
                    Save changes
                  </Button>
                  {isOwner && (
                    <Button variant="destructive" onClick={() => setConfirmDelete(true)}>Delete room</Button>
                  )}
                </div>
              </TabsContent>
            )}
          </Tabs>
        </DialogContent>
      </Dialog>

      <ConfirmDialog
        open={confirmDelete}
        onOpenChange={setConfirmDelete}
        title={`Delete #${conv.room?.name}?`}
        description="All messages and attachments will be permanently deleted. This cannot be undone."
        confirmLabel="Delete room"
        destructive
        pending={deleteRoom.isPending}
        onConfirm={() => deleteRoom.mutate()}
      />
    </>
  );
}
