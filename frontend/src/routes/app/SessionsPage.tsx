import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { authApi } from '@/api/endpoints/auth';
import { parseAxiosError } from '@/api/errors';
import { qk } from '@/api/queryKeys';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { EmptyState } from '@/components/common/EmptyState';
import { formatSessionTime } from '@/lib/datetime';

export default function SessionsPage() {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: qk.sessions(), queryFn: authApi.listSessions });
  const revoke = useMutation({
    mutationFn: (id: string) => authApi.revokeSession(id),
    onSuccess: () => qc.invalidateQueries({ queryKey: qk.sessions() }),
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  return (
    <div className="mx-auto max-w-3xl p-6">
      <h1 className="mb-4 text-2xl font-semibold">Active sessions</h1>
      {q.isLoading && <p className="text-sm text-muted-foreground">Loading…</p>}
      {q.data && q.data.length === 0 && <EmptyState title="No active sessions" />}
      {q.data && q.data.length > 0 && (
        <div className="divide-y rounded-lg border bg-card">
          {q.data.map((s) => (
            <div key={s.id} className="flex items-start justify-between gap-4 p-4">
              <div>
                <div className="flex items-center gap-2">
                  <span className="text-sm font-medium">{s.userAgent || 'Unknown device'}</span>
                  {s.current && <Badge variant="secondary">current</Badge>}
                </div>
                <p className="text-xs text-muted-foreground">IP {s.ip || '—'}</p>
                <p className="text-xs text-muted-foreground">
                  Started {formatSessionTime(s.createdAt)} · Last seen {formatSessionTime(s.lastSeenAt)}
                </p>
              </div>
              <Button
                variant="outline"
                size="sm"
                disabled={revoke.isPending}
                onClick={() => revoke.mutate(s.id)}
              >
                {s.current ? 'Sign out this device' : 'Revoke'}
              </Button>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
