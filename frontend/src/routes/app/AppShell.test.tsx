import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { render, cleanup } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';

// Mock the two UI children so we don't drag in react-query, radix, etc.
vi.mock('@/components/layout/TopMenu', () => ({ TopMenu: () => null }));
vi.mock('@/components/layout/SideList', () => ({ SideList: () => null }));

// Mock the STOMP + heartbeat plumbing — we just need to observe what the
// shell does, not actually talk to a broker.
const subscribe = vi.fn(() => () => {});
const ensureConnected = vi.fn();
const deactivateStomp = vi.fn();
const startHeartbeat = vi.fn();
const stopHeartbeat = vi.fn();

vi.mock('@/ws/stompClient', () => ({
  subscribe: (...args: unknown[]) => subscribe(...(args as [])),
  ensureConnected: () => ensureConnected(),
  deactivateStomp: () => deactivateStomp(),
}));
vi.mock('@/ws/heartbeat', () => ({
  startHeartbeat: () => startHeartbeat(),
  stopHeartbeat: () => stopHeartbeat(),
}));

// Mock the snapshot endpoint — resolve with an empty list; we only care that
// it got called with the caller's own id.
const snapshot = vi.fn(async (_ids: string[]) => [] as unknown[]);
vi.mock('@/api/endpoints/presence', () => ({
  presenceApi: { snapshot: (ids: string[]) => snapshot(ids) },
}));

describe('AppShell self-presence subscription', () => {
  beforeEach(() => {
    subscribe.mockClear();
    ensureConnected.mockClear();
    deactivateStomp.mockClear();
    startHeartbeat.mockClear();
    stopHeartbeat.mockClear();
    snapshot.mockClear();
  });

  afterEach(() => {
    cleanup();
  });

  it('subscribes to its own /topic/presence.{userId} and seeds the snapshot', async () => {
    const USER_ID = '11111111-2222-3333-4444-555555555555';

    // Seed the auth store before loading AppShell so the hook reads a real id.
    const { useAuthStore } = await import('@/stores/authStore');
    useAuthStore.setState({
      accessToken: 'tok',
      user: { id: USER_ID, email: 'x@y.z', username: 'x' },
      bootstrapped: true,
    });

    const { default: AppShell } = await import('./AppShell');

    render(
      <MemoryRouter>
        <AppShell />
      </MemoryRouter>,
    );

    // Flush the snapshot promise chain inside usePresenceStream.
    await Promise.resolve();

    expect(snapshot).toHaveBeenCalledWith([USER_ID]);
    expect(subscribe).toHaveBeenCalledWith(
      `/topic/presence.${USER_ID}`,
      expect.any(Function),
    );
    expect(startHeartbeat).toHaveBeenCalled();
  });

  it('passes an empty list when no user is authenticated (no subscription)', async () => {
    const { useAuthStore } = await import('@/stores/authStore');
    useAuthStore.setState({ accessToken: null, user: null, bootstrapped: true });

    const { default: AppShell } = await import('./AppShell');

    render(
      <MemoryRouter>
        <AppShell />
      </MemoryRouter>,
    );

    await Promise.resolve();

    // With no user, the hook short-circuits: no snapshot, no subscribe to a
    // presence topic.
    expect(snapshot).not.toHaveBeenCalled();
    const presenceSubscribeCalls = (subscribe.mock.calls as unknown as string[][]).filter(
      (args) => String(args[0] ?? '').startsWith('/topic/presence.'),
    );
    expect(presenceSubscribeCalls).toHaveLength(0);
  });
});
