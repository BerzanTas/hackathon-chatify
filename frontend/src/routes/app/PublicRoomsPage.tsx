import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { toast } from 'sonner';
import { Search } from 'lucide-react';
import { roomsApi } from '@/api/endpoints/rooms';
import { parseAxiosError } from '@/api/errors';
import { qk } from '@/api/queryKeys';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Badge } from '@/components/ui/badge';
import { EmptyState } from '@/components/common/EmptyState';

export default function PublicRoomsPage() {
  const [q, setQ] = useState('');
  const [debounced, setDebounced] = useState('');
  const navigate = useNavigate();
  const qc = useQueryClient();

  const query = useQuery({
    queryKey: qk.publicRooms(debounced, 0),
    queryFn: () => roomsApi.listPublic({ q: debounced || undefined, page: 0, size: 50 }),
  });

  const join = useMutation({
    mutationFn: (id: string) => roomsApi.join(id),
    onSuccess: (room) => {
      qc.invalidateQueries({ queryKey: qk.myRooms() });
      qc.invalidateQueries({ queryKey: qk.myConversations() });
      navigate(`/app/c/${room.id}`);
    },
    onError: (err) => toast.error(parseAxiosError(err).message),
  });

  return (
    <div className="mx-auto flex max-w-4xl flex-1 flex-col gap-4 p-6">
      <h1 className="text-2xl font-semibold">Public rooms</h1>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          setDebounced(q.trim());
        }}
        className="flex items-center gap-2"
      >
        <div className="relative flex-1">
          <Search className="pointer-events-none absolute left-2 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" />
          <Input
            className="pl-8"
            placeholder="Search rooms by name or description"
            value={q}
            onChange={(e) => setQ(e.target.value)}
          />
        </div>
        <Button type="submit" variant="outline">Search</Button>
      </form>
      {query.isLoading && <p className="text-sm text-muted-foreground">Loading…</p>}
      {query.data && query.data.length === 0 && (
        <EmptyState title="No rooms found" description="Try a different search or create your own." />
      )}
      <ul className="divide-y rounded-lg border bg-card">
        {query.data?.map((r) => (
          <li key={r.id} className="flex items-start justify-between gap-4 p-4">
            <div className="min-w-0">
              <div className="flex items-center gap-2">
                <span className="font-medium">#{r.name}</span>
                <Badge variant="secondary">{r.memberCount} members</Badge>
              </div>
              <p className="line-clamp-2 text-sm text-muted-foreground">{r.description || 'No description.'}</p>
            </div>
            <Button size="sm" onClick={() => join.mutate(r.id)} disabled={join.isPending}>Join</Button>
          </li>
        ))}
      </ul>
    </div>
  );
}
