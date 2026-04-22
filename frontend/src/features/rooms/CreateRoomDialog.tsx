import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { toast } from 'sonner';
import { roomsApi } from '@/api/endpoints/rooms';
import { parseAxiosError } from '@/api/errors';
import { qk } from '@/api/queryKeys';
import { Button } from '@/components/ui/button';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { ROOM_NAME_REGEX } from '@/lib/validators';
import type { RoomVisibility } from '@/types/api';

export function CreateRoomDialog({ trigger }: { trigger: React.ReactNode }) {
  const [open, setOpen] = useState(false);
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [visibility, setVisibility] = useState<RoomVisibility>('PUBLIC');
  const qc = useQueryClient();
  const navigate = useNavigate();

  const create = useMutation({
    mutationFn: roomsApi.create,
    onSuccess: (room) => {
      toast.success(`Created #${room.name}`);
      qc.invalidateQueries({ queryKey: qk.myRooms() });
      qc.invalidateQueries({ queryKey: qk.myConversations() });
      setOpen(false);
      setName('');
      setDescription('');
      setVisibility('PUBLIC');
      navigate(`/app/c/${room.id}`);
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  const canSubmit = ROOM_NAME_REGEX.test(name) && description.length <= 2000;

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogTrigger asChild>{trigger}</DialogTrigger>
      <DialogContent>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            if (!canSubmit) return;
            create.mutate({ name, description: description || undefined, visibility });
          }}
          className="flex flex-col gap-4"
        >
          <DialogHeader>
            <DialogTitle>Create room</DialogTitle>
            <DialogDescription>Rooms hold group conversations and optional admins.</DialogDescription>
          </DialogHeader>
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="name">Name</Label>
            <Input id="name" value={name} onChange={(e) => setName(e.target.value)} placeholder="e.g. engineering" />
            {name && !ROOM_NAME_REGEX.test(name) && (
              <p className="text-xs text-destructive">
                3–32 chars; letters, digits, . _ -; cannot start with punctuation.
              </p>
            )}
          </div>
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="desc">Description (optional)</Label>
            <Textarea id="desc" value={description} onChange={(e) => setDescription(e.target.value)} maxLength={2000} />
          </div>
          <div className="flex flex-col gap-1.5">
            <Label>Visibility</Label>
            <div className="flex gap-4 text-sm">
              <label className="flex items-center gap-2">
                <input
                  type="radio"
                  name="visibility"
                  value="PUBLIC"
                  checked={visibility === 'PUBLIC'}
                  onChange={() => setVisibility('PUBLIC')}
                />
                Public
              </label>
              <label className="flex items-center gap-2">
                <input
                  type="radio"
                  name="visibility"
                  value="PRIVATE"
                  checked={visibility === 'PRIVATE'}
                  onChange={() => setVisibility('PRIVATE')}
                />
                Private (invite-only)
              </label>
            </div>
          </div>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setOpen(false)}>Cancel</Button>
            <Button type="submit" disabled={!canSubmit || create.isPending}>
              {create.isPending ? 'Creating…' : 'Create room'}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
