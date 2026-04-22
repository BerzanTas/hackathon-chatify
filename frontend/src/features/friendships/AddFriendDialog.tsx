import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { friendshipsApi } from '@/api/endpoints/friendships';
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

export function AddFriendDialog({ trigger, presetUsername }: { trigger: React.ReactNode; presetUsername?: string }) {
  const [open, setOpen] = useState(false);
  const [username, setUsername] = useState(presetUsername ?? '');
  const [message, setMessage] = useState('');
  const qc = useQueryClient();
  const req = useMutation({
    mutationFn: friendshipsApi.request,
    onSuccess: () => {
      toast.success('Friend request sent.');
      qc.invalidateQueries({ queryKey: qk.friendships('outgoing') });
      setOpen(false);
      setUsername('');
      setMessage('');
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });
  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogTrigger asChild>{trigger}</DialogTrigger>
      <DialogContent>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            if (username.trim()) req.mutate({ username: username.trim(), message: message.trim() || undefined });
          }}
          className="flex flex-col gap-4"
        >
          <DialogHeader>
            <DialogTitle>Add a friend</DialogTitle>
            <DialogDescription>Send a friend request by username.</DialogDescription>
          </DialogHeader>
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="username">Username</Label>
            <Input id="username" value={username} onChange={(e) => setUsername(e.target.value)} />
          </div>
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="msg">Message (optional)</Label>
            <Textarea id="msg" value={message} onChange={(e) => setMessage(e.target.value)} maxLength={280} rows={3} />
          </div>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setOpen(false)}>Cancel</Button>
            <Button type="submit" disabled={!username.trim() || req.isPending}>
              {req.isPending ? 'Sending…' : 'Send request'}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
