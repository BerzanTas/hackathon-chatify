import { create } from 'zustand';
import type { PresenceState, UUID } from '@/types/api';

interface PresenceEntry {
  state: PresenceState;
  at: string;
  username: string;
}

interface PresenceStoreState {
  map: Record<UUID, PresenceEntry>;
  set(userId: UUID, entry: PresenceEntry): void;
  setMany(entries: Array<[UUID, PresenceEntry]>): void;
  reset(): void;
}

// Monotonic merge: the REST snapshot and the live STOMP topic race. If a
// snapshot response lands after a live broadcast has already delivered a newer
// event for the same user, naively overwriting would drop the fresh state
// back to the stale snapshot value. Compare `at` numerically via Date.parse —
// string comparison is unsafe because Jackson's ISO-8601 output has variable
// fractional-second precision ("…:00Z" vs "…:00.5Z") and `.` < `Z` in ASCII
// so the stringy compare inverts two timestamps that differ only in fraction.
function atMillis(at: string): number {
  const ms = Date.parse(at);
  return Number.isFinite(ms) ? ms : 0;
}

function applyEntry(
  map: Record<UUID, PresenceEntry>,
  userId: UUID,
  entry: PresenceEntry,
): Record<UUID, PresenceEntry> {
  const existing = map[userId];
  if (existing && atMillis(existing.at) >= atMillis(entry.at)) return map;
  return { ...map, [userId]: entry };
}

export const usePresenceStore = create<PresenceStoreState>((set) => ({
  map: {},
  set: (userId, entry) =>
    set((s) => {
      const next = applyEntry(s.map, userId, entry);
      return next === s.map ? s : { map: next };
    }),
  setMany: (entries) =>
    set((s) => {
      let next = s.map;
      for (const [id, e] of entries) {
        next = applyEntry(next, id, e);
      }
      return next === s.map ? s : { map: next };
    }),
  // Called on logout / auth failure so a subsequent login does not render the
  // previous session's stale online/offline dots until fresh events arrive.
  reset: () => set({ map: {} }),
}));

export function presenceOf(userId: UUID | undefined | null): PresenceState {
  if (!userId) return 'OFFLINE';
  return usePresenceStore.getState().map[userId]?.state ?? 'OFFLINE';
}
