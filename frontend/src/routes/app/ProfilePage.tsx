import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { authApi } from '@/api/endpoints/auth';
import { parseAxiosError } from '@/api/errors';
import { qk } from '@/api/queryKeys';
import { useAuthStore } from '@/stores/authStore';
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
import { PASSWORD_MAX, PASSWORD_MIN } from '@/lib/validators';

export default function ProfilePage() {
  const user = useAuthStore((s) => s.user);
  const clearAuth = useAuthStore((s) => s.clearAuth);
  const navigate = useNavigate();
  const qc = useQueryClient();
  const [cur, setCur] = useState('');
  const [nxt, setNxt] = useState('');
  const [cfm, setCfm] = useState('');
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [confirmName, setConfirmName] = useState('');

  const change = useMutation({
    mutationFn: authApi.changePassword,
    onSuccess: () => {
      toast.success('Password updated.');
      setCur('');
      setNxt('');
      setCfm('');
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  const del = useMutation({
    mutationFn: authApi.deleteMyAccount,
    onSuccess: () => {
      toast.success('Account deleted.');
      clearAuth();
      qc.clear();
      navigate('/login', { replace: true });
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  const canSubmit = cur && nxt.length >= PASSWORD_MIN && nxt.length <= PASSWORD_MAX && nxt === cfm;
  const canDelete = !!user && confirmName === user.username && !del.isPending;

  return (
    <div className="mx-auto flex max-w-xl flex-col gap-8 p-6">
      <div>
        <h1 className="mb-2 text-2xl font-semibold">Profile</h1>
        <dl className="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-1 text-sm">
          <dt className="text-muted-foreground">Username</dt>
          <dd>{user?.username}</dd>
          <dt className="text-muted-foreground">Email</dt>
          <dd>{user?.email}</dd>
        </dl>
      </div>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          if (!canSubmit) return;
          change.mutate({ currentPassword: cur, newPassword: nxt });
        }}
        className="flex flex-col gap-4 rounded-lg border bg-card p-6"
      >
        <h2 className="text-lg font-semibold">Change password</h2>
        <div className="flex flex-col gap-1.5">
          <Label htmlFor="cur">Current password</Label>
          <Input id="cur" type="password" autoComplete="current-password" value={cur} onChange={(e) => setCur(e.target.value)} required />
        </div>
        <div className="flex flex-col gap-1.5">
          <Label htmlFor="nxt">New password</Label>
          <Input id="nxt" type="password" autoComplete="new-password" value={nxt} onChange={(e) => setNxt(e.target.value)} required />
        </div>
        <div className="flex flex-col gap-1.5">
          <Label htmlFor="cfm">Confirm</Label>
          <Input id="cfm" type="password" autoComplete="new-password" value={cfm} onChange={(e) => setCfm(e.target.value)} required />
        </div>
        <Button type="submit" disabled={!canSubmit || change.isPending} className="self-start">
          {change.isPending ? 'Updating…' : 'Update password'}
        </Button>
      </form>

      <section className="flex flex-col gap-4 rounded-lg border border-destructive/30 bg-card p-6">
        <div>
          <h2 className="text-lg font-semibold text-destructive">Delete account</h2>
          <p className="mt-1 text-sm text-muted-foreground">
            Removes your account, every room you own, and all messages and attachments in those rooms. Messages you sent in other rooms or DMs remain but are shown as from a deleted user. This cannot be undone.
          </p>
        </div>
        <Dialog
          open={deleteOpen}
          onOpenChange={(open) => {
            setDeleteOpen(open);
            if (!open) setConfirmName('');
          }}
        >
          <DialogTrigger asChild>
            <Button variant="destructive" className="self-start">Delete account</Button>
          </DialogTrigger>
          <DialogContent>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                if (canDelete) del.mutate();
              }}
              className="flex flex-col gap-4"
            >
              <DialogHeader>
                <DialogTitle>Delete account</DialogTitle>
                <DialogDescription>
                  This is permanent. Your owned rooms and their messages and attachments will be deleted. Your DMs and messages in rooms you don't own will remain but show as from a deleted user.
                </DialogDescription>
              </DialogHeader>
              <div className="flex flex-col gap-1.5">
                <Label htmlFor="confirm-name">
                  Type your username (<span className="font-mono font-semibold">{user?.username}</span>) to confirm
                </Label>
                <Input
                  id="confirm-name"
                  autoComplete="off"
                  value={confirmName}
                  onChange={(e) => setConfirmName(e.target.value)}
                />
              </div>
              <DialogFooter>
                <Button type="button" variant="outline" onClick={() => setDeleteOpen(false)}>
                  Cancel
                </Button>
                <Button type="submit" variant="destructive" disabled={!canDelete}>
                  {del.isPending ? 'Deleting…' : 'Delete account'}
                </Button>
              </DialogFooter>
            </form>
          </DialogContent>
        </Dialog>
      </section>
    </div>
  );
}
