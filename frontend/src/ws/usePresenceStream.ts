import { useEffect, useMemo } from 'react';
import { subscribe, ensureConnected } from '@/ws/stompClient';
import { usePresenceStore } from '@/stores/presenceStore';
import { presenceApi } from '@/api/endpoints/presence';
import type { PresenceEvent } from '@/types/ws';
import type { UUID } from '@/types/api';

export function usePresenceStream(userIds: UUID[]) {
  const setPresence = usePresenceStore((s) => s.set);
  const setManyPresence = usePresenceStore((s) => s.setMany);

  // Callers (SideList, ContactsPage, MembersPanel) rebuild their userIds array
  // on every render. We collapse to a deterministic comma-separated key so
  // equal-content arrays map to the same key. The effect below then depends
  // only on `key`, not the array reference — so a re-render with identical
  // content does NOT re-fire a snapshot or re-subscribe to the same topics.
  // That storm used to run the snapshot + subscribe on every upstream render,
  // and any of those extra snapshots hitting a transient empty-hash window
  // would clobber the store back to OFFLINE.
  const key = useMemo(() => {
    const unique = Array.from(new Set(userIds)).sort();
    return unique.join(',');
  }, [userIds]);

  useEffect(() => {
    if (key.length === 0) return;
    const stableIds = key.split(',');
    ensureConnected();

    let cancelled = false;
    presenceApi
      .snapshot(stableIds)
      .then((events) => {
        if (cancelled || events.length === 0) return;
        setManyPresence(
          events.map((ev) => [ev.userId, { state: ev.state, at: ev.at, username: ev.username }]),
        );
      })
      .catch(() => {
        // snapshot is best-effort; live updates will still flow over the topic
      });

    const unsubs = stableIds.map((uid) =>
      subscribe(`/topic/presence.${uid}`, (body) => {
        try {
          const ev = JSON.parse(body) as PresenceEvent;
          setPresence(ev.userId, { state: ev.state, at: ev.at, username: ev.username });
        } catch {
          // ignore
        }
      }),
    );
    return () => {
      cancelled = true;
      for (const u of unsubs) u();
    };
  }, [key, setPresence, setManyPresence]);
}
