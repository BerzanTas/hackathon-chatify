import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { toast } from 'sonner';
import { roomsApi } from '@/api/endpoints/rooms';
import { parseAxiosError } from '@/api/errors';
import { qk } from '@/api/queryKeys';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

export function InvitationsInbox() {
  const qc = useQueryClient();
  const navigate = useNavigate();
  const q = useQuery({ queryKey: qk.myInvitations(), queryFn: roomsApi.myInvitations });
  const join = useMutation({
    mutationFn: (id: string) => roomsApi.join(id),
    onSuccess: (room) => {
      qc.invalidateQueries({ queryKey: qk.myRooms() });
      qc.invalidateQueries({ queryKey: qk.myConversations() });
      qc.invalidateQueries({ queryKey: qk.myInvitations() });
      navigate(`/app/c/${room.id}`);
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  if (!q.data || q.data.length === 0) return null;
  return (
    <div className="flex flex-col gap-1 border-b px-3 py-2">
      <div className="flex items-center justify-between">
        <span className="text-xs font-semibold uppercase text-muted-foreground">Invitations</span>
        <Badge variant="outline">{q.data.length}</Badge>
      </div>
      <ul className="flex flex-col gap-1">
        {q.data.map((inv) => (
          <li key={`${inv.roomId}-${inv.userId}`} className="flex items-center justify-between rounded-md px-2 py-1 hover:bg-accent">
            <div className="min-w-0">
              <p className="truncate text-sm font-medium">#{inv.roomName}</p>
              <p className="truncate text-xs text-muted-foreground">from {inv.invitedByUsername}</p>
            </div>
            <Button size="sm" variant="secondary" onClick={() => join.mutate(inv.roomId)} disabled={join.isPending}>
              Accept
            </Button>
          </li>
        ))}
      </ul>
    </div>
  );
}
