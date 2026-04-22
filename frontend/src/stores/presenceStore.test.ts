import { beforeEach, describe, expect, it } from 'vitest';
import { usePresenceStore } from './presenceStore';
import type { PresenceState } from '@/types/api';

const UID_A = '00000000-0000-0000-0000-0000000000aa';

function entry(state: PresenceState, at: string) {
  return { state, at, username: 'alice' };
}

describe('presenceStore — monotonic merge', () => {
  beforeEach(() => {
    usePresenceStore.getState().reset();
  });

  it('applies a first event for a user', () => {
    const e = entry('ONLINE', '2026-04-21T10:00:00Z');
    usePresenceStore.getState().set(UID_A, e);
    expect(usePresenceStore.getState().map[UID_A]).toEqual(e);
  });

  it('overwrites when the new event is newer', () => {
    usePresenceStore.getState().set(UID_A, entry('OFFLINE', '2026-04-21T10:00:00Z'));
    usePresenceStore.getState().set(UID_A, entry('ONLINE', '2026-04-21T10:05:00Z'));
    expect(usePresenceStore.getState().map[UID_A]?.state).toBe('ONLINE');
  });

  it('does NOT overwrite when the new event is older (late snapshot cannot clobber fresh broadcast)', () => {
    // Live broadcast arrives first with a fresh timestamp …
    usePresenceStore.getState().set(UID_A, entry('ONLINE', '2026-04-21T10:05:00Z'));
    // … then a slow REST snapshot response from an earlier moment.
    usePresenceStore.getState().set(UID_A, entry('OFFLINE', '2026-04-21T10:00:00Z'));
    expect(usePresenceStore.getState().map[UID_A]?.state).toBe('ONLINE');
  });

  it('is a no-op when `at` is equal (avoids thrashing on duplicate events)', () => {
    const at = '2026-04-21T10:00:00Z';
    usePresenceStore.getState().set(UID_A, entry('ONLINE', at));
    const firstRef = usePresenceStore.getState().map;
    usePresenceStore.getState().set(UID_A, entry('AFK', at)); // same `at` → dropped
    expect(usePresenceStore.getState().map).toBe(firstRef);
    expect(usePresenceStore.getState().map[UID_A]?.state).toBe('ONLINE');
  });

  it('setMany applies each entry through the same monotonic gate', () => {
    const UID_B = '00000000-0000-0000-0000-0000000000bb';
    usePresenceStore.getState().set(UID_A, entry('ONLINE', '2026-04-21T10:05:00Z'));
    usePresenceStore.getState().setMany([
      [UID_A, entry('OFFLINE', '2026-04-21T10:00:00Z')], // older → dropped
      [UID_B, entry('AFK', '2026-04-21T10:05:00Z')],     // new entry → applied
    ]);
    expect(usePresenceStore.getState().map[UID_A]?.state).toBe('ONLINE');
    expect(usePresenceStore.getState().map[UID_B]?.state).toBe('AFK');
  });

  it('reset clears the whole map', () => {
    usePresenceStore.getState().set(UID_A, entry('ONLINE', '2026-04-21T10:05:00Z'));
    usePresenceStore.getState().reset();
    expect(usePresenceStore.getState().map).toEqual({});
  });
});
