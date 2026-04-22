import { useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { useMutation } from '@tanstack/react-query';
import { toast } from 'sonner';
import { authApi } from '@/api/endpoints/auth';
import { parseAxiosError } from '@/api/errors';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { PASSWORD_MAX, PASSWORD_MIN } from '@/lib/validators';

export default function ResetConfirmPage() {
  const [params] = useSearchParams();
  const token = params.get('token') ?? '';
  const [pw, setPw] = useState('');
  const [confirm, setConfirm] = useState('');
  const navigate = useNavigate();
  const req = useMutation({
    mutationFn: authApi.confirmReset,
    onSuccess: () => {
      toast.success('Password updated. Please sign in.');
      navigate('/login', { replace: true });
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });
  const valid = token.length > 0 && pw.length >= PASSWORD_MIN && pw.length <= PASSWORD_MAX && pw === confirm;
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        if (!valid) return;
        req.mutate({ token, newPassword: pw });
      }}
      className="mx-auto flex w-full max-w-sm flex-col gap-4 rounded-lg border bg-card p-6 shadow-sm"
    >
      <h1 className="text-xl font-semibold">Set new password</h1>
      {!token && <p className="text-sm text-destructive">Missing or invalid reset token.</p>}
      <div className="flex flex-col gap-1.5">
        <Label htmlFor="pw">New password</Label>
        <Input id="pw" type="password" autoComplete="new-password" value={pw} onChange={(e) => setPw(e.target.value)} required />
      </div>
      <div className="flex flex-col gap-1.5">
        <Label htmlFor="pw2">Confirm</Label>
        <Input id="pw2" type="password" autoComplete="new-password" value={confirm} onChange={(e) => setConfirm(e.target.value)} required />
        {confirm && pw !== confirm && <p className="text-xs text-destructive">Passwords don't match.</p>}
      </div>
      <Button type="submit" disabled={!valid || req.isPending}>
        {req.isPending ? 'Updating…' : 'Update password'}
      </Button>
      <Link to="/login" className="text-center text-sm text-primary hover:underline">
        Back to sign in
      </Link>
    </form>
  );
}
