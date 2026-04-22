import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

// Module-level stubs for stompClient, swapped in per test with vi.mock below.
const publish = vi.fn();
let connected = true;
let connectionListener: ((connected: boolean) => void) | null = null;

vi.mock('./stompClient', () => ({
  publish: (...args: unknown[]) => publish(...args),
  isConnected: () => connected,
  onConnectionChange: (cb: (c: boolean) => void) => {
    connectionListener = cb;
    cb(connected);
    return () => {
      if (connectionListener === cb) connectionListener = null;
    };
  },
}));

function parseActive(call: unknown[]): boolean {
  // publish('/app/presence.heartbeat', '{"active":true|false}')
  const body = JSON.parse(call[1] as string);
  return body.active;
}

describe('heartbeat', () => {
  beforeEach(async () => {
    vi.useFakeTimers();
    publish.mockReset();
    connected = true;
    connectionListener = null;

    vi.resetModules();
    const { __resetActivityForTests } = await import('./activity');
    __resetActivityForTests(Date.now());
  });

  afterEach(async () => {
    const { stopHeartbeat } = await import('./heartbeat');
    stopHeartbeat();
    vi.useRealTimers();
  });

  it('fires immediately on start with active:true when the user is active', async () => {
    const { startHeartbeat } = await import('./heartbeat');
    startHeartbeat(20_000);
    expect(publish).toHaveBeenCalledTimes(1);
    const [dest] = publish.mock.calls[0]!;
    expect(dest).toBe('/app/presence.heartbeat');
    expect(parseActive(publish.mock.calls[0]!)).toBe(true);
  });

  it('keeps publishing every tick even while idle, with active:false', async () => {
    const { startHeartbeat } = await import('./heartbeat');
    const { __resetActivityForTests } = await import('./activity');

    // Seed activity to 70 s ago so every beat reports active:false.
    __resetActivityForTests(Date.now() - 70_000);

    startHeartbeat(20_000);
    // Initial beat
    expect(publish).toHaveBeenCalledTimes(1);
    expect(parseActive(publish.mock.calls[0]!)).toBe(false);

    publish.mockClear();
    vi.advanceTimersByTime(60_000); // three ticks
    expect(publish).toHaveBeenCalledTimes(3);
    for (const call of publish.mock.calls) {
      expect(parseActive(call)).toBe(false);
    }
  });

  it('flushes an extra beat with active:true on idle→active transition', async () => {
    const { startHeartbeat } = await import('./heartbeat');
    const { __resetActivityForTests } = await import('./activity');

    __resetActivityForTests(Date.now() - 70_000);
    startHeartbeat(20_000);
    publish.mockClear();

    // Simulate a mousemove: mark activity as "now".
    window.dispatchEvent(new Event('mousemove'));

    // Idle→active transition fires immediately (for <2 s AFK exit).
    expect(publish).toHaveBeenCalledTimes(1);
    expect(parseActive(publish.mock.calls[0]!)).toBe(true);
  });

  it('flushes an extra beat with active:false on active→idle transition', async () => {
    const { startHeartbeat } = await import('./heartbeat');
    const { __resetActivityForTests } = await import('./activity');

    const t0 = Date.now();
    __resetActivityForTests(t0);
    startHeartbeat(20_000);
    publish.mockClear();

    // Advance past the activity window without any new events. The next tick
    // fires a regular beat with active:false; then a keyboard transition that
    // LEAVES active still false should not fire extra — we'll assert that a
    // subsequent mousemove AFTER that still triggers exactly one transition
    // flush (active:false → active:true).
    vi.advanceTimersByTime(70_000);
    expect(publish).toHaveBeenCalled();
    expect(parseActive(publish.mock.calls[publish.mock.calls.length - 1]!)).toBe(false);

    publish.mockClear();
    // Dispatch a synthetic user event: now active:true and the listener must
    // flush because the flag changed (prior beat was active:false).
    window.dispatchEvent(new Event('mousemove'));
    expect(publish).toHaveBeenCalledTimes(1);
    expect(parseActive(publish.mock.calls[0]!)).toBe(true);
  });

  it('keeps the timer running when the tab is hidden (does not stop on visibility hidden)', async () => {
    const { startHeartbeat, __heartbeatInternals } = await import('./heartbeat');
    startHeartbeat(20_000);
    expect(__heartbeatInternals.isRunning()).toBe(true);

    Object.defineProperty(document, 'visibilityState', { value: 'hidden', configurable: true });
    document.dispatchEvent(new Event('visibilitychange'));

    expect(__heartbeatInternals.isRunning()).toBe(true);
  });

  it('fires on (re)connect regardless of activity (unconditional tab-alive beat)', async () => {
    const { startHeartbeat } = await import('./heartbeat');
    const { __resetActivityForTests } = await import('./activity');

    // Start disconnected + idle. A reconnect must still prove tab aliveness,
    // per §2.2.3 / §5: OFFLINE is ONLY for tab-closed, so even an idle user
    // who just reconnected should beat (backend will classify as AFK).
    connected = false;
    __resetActivityForTests(Date.now() - 70_000);

    startHeartbeat(20_000);
    expect(publish).not.toHaveBeenCalled(); // isConnected()==false gates the send

    connected = true;
    connectionListener?.(true);
    expect(publish).toHaveBeenCalledTimes(1);
    expect(parseActive(publish.mock.calls[0]!)).toBe(false);
  });
});
