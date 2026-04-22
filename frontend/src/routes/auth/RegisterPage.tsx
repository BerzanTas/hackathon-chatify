import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { authApi } from '@/api/endpoints/auth';
import { parseAxiosError } from '@/api/errors';
import { qk } from '@/api/queryKeys';
import { useAuthStore } from '@/stores/authStore';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { PASSWORD_MAX, PASSWORD_MIN, USERNAME_REGEX } from '@/lib/validators';

export default function RegisterPage() {
  const [email, setEmail] = useState('');
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const navigate = useNavigate();
  const qc = useQueryClient();
  const setAuth = useAuthStore((s) => s.setAuth);

  const register = useMutation({
    mutationFn: authApi.register,
    onSuccess: (data) => {
      setAuth(data.accessToken, data.user);
      qc.setQueryData(qk.me(), data.user);
      navigate('/app', { replace: true });
    },
    onError: (err) => {
      const api = parseAxiosError(err);
      toast.error(api.message || 'Registration failed');
    },
  });

  const canSubmit =
    email.includes('@') &&
    USERNAME_REGEX.test(username) &&
    password.length >= PASSWORD_MIN &&
    password.length <= PASSWORD_MAX &&
    password === confirm;

  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        if (!canSubmit) return;
        register.mutate({ email, username, password });
      }}
      className="mx-auto flex w-full max-w-sm flex-col gap-4 rounded-lg border bg-card p-6 shadow-sm"
    >
      <h1 className="text-xl font-semibold">Create account</h1>
      <div className="flex flex-col gap-1.5">
        <Label htmlFor="email">Email</Label>
        <Input id="email" type="email" autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} required />
      </div>
      <div className="flex flex-col gap-1.5">
        <Label htmlFor="username">Username</Label>
        <Input
          id="username"
          autoComplete="username"
          value={username}
          onChange={(e) => setUsername(e.target.value)}
          required
          placeholder="3–32 chars: letters, digits, . _ -"
        />
        {username && !USERNAME_REGEX.test(username) && (
          <p className="text-xs text-destructive">Invalid username format.</p>
        )}
      </div>
      <div className="flex flex-col gap-1.5">
        <Label htmlFor="password">Password</Label>
        <Input
          id="password"
          type="password"
          autoComplete="new-password"
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          required
        />
      </div>
      <div className="flex flex-col gap-1.5">
        <Label htmlFor="confirm">Confirm password</Label>
        <Input
          id="confirm"
          type="password"
          autoComplete="new-password"
          value={confirm}
          onChange={(e) => setConfirm(e.target.value)}
          required
        />
        {confirm && password !== confirm && <p className="text-xs text-destructive">Passwords don't match.</p>}
      </div>
      <Button type="submit" disabled={!canSubmit || register.isPending}>
        {register.isPending ? 'Creating…' : 'Create account'}
      </Button>
      <p className="text-center text-sm text-muted-foreground">
        Already have an account?{' '}
        <Link to="/login" className="text-primary hover:underline">
          Sign in
        </Link>
      </p>
    </form>
  );
}
