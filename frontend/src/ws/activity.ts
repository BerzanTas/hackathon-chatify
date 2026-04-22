// Tracks whether the current tab has seen a user interaction recently. The
// presence heartbeat consults this module to decide whether to send a ping:
// only tabs that had activity within the last `onlineThreshold` are counted as
// contributing to ONLINE state on the backend (§2.2.2 "AFK after 1 minute of
// inactivity in a tab").

type Listener = () => void;

const listeners = new Set<Listener>();
let lastActivityAt = Date.now();
let started = false;

const ACTIVITY_EVENTS: Array<keyof WindowEventMap> = [
  'mousemove',
  'mousedown',
  'keydown',
  'scroll',
  'touchstart',
  'focus',
];

function mark() {
  lastActivityAt = Date.now();
  for (const cb of listeners) cb();
}

// Exposed so the heartbeat module can explicitly stamp activity when it
// observes a user-facing event it handles itself (e.g. tab becoming visible
// after background throttling, or window regaining focus). These events are
// already in ACTIVITY_EVENTS so `mark()` runs via the listener — but calling
// it directly lets the heartbeat module send a beat in the same turn without
// racing the listener.
export { mark as markActivityNow };

function onVisibilityChange() {
  if (document.visibilityState === 'visible') mark();
}

export function startActivityTracking() {
  if (started || typeof window === 'undefined') return;
  started = true;
  for (const ev of ACTIVITY_EVENTS) {
    window.addEventListener(ev, mark, { passive: true, capture: true });
  }
  document.addEventListener('visibilitychange', onVisibilityChange);
  // NB: don't reset lastActivityAt here — module init seeds it to Date.now()
  // on first load, and tests need to be able to seed an idle baseline via
  // __resetActivityForTests before calling startHeartbeat.
}

export function stopActivityTracking() {
  if (!started || typeof window === 'undefined') return;
  for (const ev of ACTIVITY_EVENTS) {
    window.removeEventListener(ev, mark, { capture: true } as EventListenerOptions);
  }
  document.removeEventListener('visibilitychange', onVisibilityChange);
  started = false;
}

export function getLastActivityAt(): number {
  return lastActivityAt;
}

export function isActive(withinMs: number, now: number = Date.now()): boolean {
  return now - lastActivityAt < withinMs;
}

export function onActivity(cb: Listener): () => void {
  listeners.add(cb);
  return () => {
    listeners.delete(cb);
  };
}

// Test-only reset hook.
export function __resetActivityForTests(seed: number = Date.now()) {
  lastActivityAt = seed;
  listeners.clear();
  started = false;
}
