import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation } from '@tanstack/react-query';
import { toast } from 'sonner';
import { authApi } from '@/api/endpoints/auth';
import { parseAxiosError } from '@/api/errors';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';

export default function ResetRequestPage() {
  const [email, setEmail] = useState('');
  const [sent, setSent] = useState(false);
  const req = useMutation({
    mutationFn: authApi.requestReset,
    onSuccess: () => setSent(true),
    onError: (err) => toast.error(parseAxiosError(err).message),
  });
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        req.mutate({ email });
      }}
      className="mx-auto flex w-full max-w-sm flex-col gap-4 rounded-lg border bg-card p-6 shadow-sm"
    >
      <h1 className="text-xl font-semibold">Forgot password</h1>
      {sent ? (
        <p className="text-sm text-muted-foreground">
          If the email exists, a reset link has been sent. Check your inbox.
        </p>
      ) : (
        <>
          <p className="text-sm text-muted-foreground">Enter your email to reset your password.</p>
          <div className="flex flex-col gap-1.5">
            <Label htmlFor="email">Email</Label>
            <Input id="email" type="email" value={email} onChange={(e) => setEmail(e.target.value)} required />
          </div>
          <Button type="submit" disabled={req.isPending}>
            {req.isPending ? 'Sending…' : 'Send reset link'}
          </Button>
        </>
      )}
      <Link to="/login" className="text-center text-sm text-primary hover:underline">
        Back to sign in
      </Link>
    </form>
  );
}
