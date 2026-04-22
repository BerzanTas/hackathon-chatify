import { onConnectionChange, publish, isConnected } from './stompClient';
import {
  getLastActivityAt,
  isActive,
  markActivityNow,
  onActivity,
  startActivityTracking,
  stopActivityTracking,
} from './activity';

// Must match backend `app.presence.online-threshold` (default 60 s). A tab
// reports itself as `active` if the user interacted with it within this window
// — the backend uses that to split ONLINE from AFK per §2.2.2.
const ACTIVITY_WINDOW_MS = 60_000;
// The beat is the tab's "still alive" signal (§2.2.3 / §5: offline means the
// tab is *closed*, not merely idle). 20 s gives us ~4 beats per minute so a
// couple of dropped packets won't let the backend's tab-TTL expire.
const DEFAULT_INTERVAL_MS = 20_000;

interface HeartbeatHandles {
  timer: number | null;
  unsubActivity: (() => void) | null;
  unsubConn: (() => void) | null;
  wasActive: boolean;
  intervalMs: number;
  started: boolean;
}

const state: HeartbeatHandles = {
  timer: null,
  unsubActivity: null,
  unsubConn: null,
  wasActive: false,
  intervalMs: DEFAULT_INTERVAL_MS,
  started: false,
};

function send() {
  if (!isConnected()) return;
  const active = isActive(ACTIVITY_WINDOW_MS);
  publish('/app/presence.heartbeat', JSON.stringify({ active }));
  state.wasActive = active;
}

function tick() {
  // Fire unconditionally while the tab is alive. The payload's `active` flag
  // tells the backend whether to refresh the tab's activeAt (→ ONLINE) or to
  // preserve the prior one (allowing the next backend tick to flip to AFK).
  send();
}

function startTimer() {
  if (state.timer !== null) return;
  state.timer = window.setInterval(tick, state.intervalMs);
}

function stopTimer() {
  if (state.timer !== null) {
    window.clearInterval(state.timer);
    state.timer = null;
  }
}

function onVisibility() {
  if (document.visibilityState === 'visible') {
    // Refocus is a user interaction — stamp activity and send one beat
    // immediately so observers flip us back to ONLINE within §3.2's 2 s budget.
    // We do NOT stop the timer on `hidden`: per §2.2.3 a hidden-but-open tab
    // must still be considered "alive". Chromium throttles background
    // setInterval to ~1/min which still fits under the backend's tab-TTL, and
    // Safari suspending entirely is exactly the "offloaded by browser as
    // inactive" clause from §2.2.3 → OFFLINE is correct.
    markActivityNow();
    send();
  }
}

function onFocus() {
  // `focus` is already in ACTIVITY_EVENTS and fires `mark()` via the listener,
  // but that alone won't flush a heartbeat. Calling send() here ensures
  // focus-from-idle doesn't have to wait up to 20 s for the next tick.
  markActivityNow();
  send();
}

export function startHeartbeat(intervalMs: number = DEFAULT_INTERVAL_MS) {
  if (state.started) return;
  state.started = true;
  state.intervalMs = intervalMs;

  startActivityTracking();
  state.wasActive = isActive(ACTIVITY_WINDOW_MS);

  state.unsubConn = onConnectionChange((connected) => {
    // On (re)connect always prove the tab is alive. The payload carries the
    // current activity flag so the backend still classifies us correctly —
    // an idle user who reconnects should surface as AFK, not ONLINE.
    if (connected) send();
  });

  // Flush immediately on BOTH edges. idle→active so the user exits AFK within
  // the <2 s budget (§3.2); active→idle so observers see the AFK flip on the
  // next aggregator tick (<2 s) instead of waiting up to 20 s for the next
  // scheduled beat.
  state.unsubActivity = onActivity(() => {
    const nowActive = isActive(ACTIVITY_WINDOW_MS);
    if (nowActive !== state.wasActive) send();
  });

  if (typeof document !== 'undefined') {
    document.addEventListener('visibilitychange', onVisibility);
  }
  if (typeof window !== 'undefined') {
    window.addEventListener('focus', onFocus);
  }

  startTimer();
  // The initial beat is handled by the `onConnectionChange` callback — stomp
  // client invokes new listeners synchronously with the current connected
  // state, so if the WS is already up we'll have beaten by the time we return.
}

export function stopHeartbeat() {
  stopTimer();
  state.unsubActivity?.();
  state.unsubActivity = null;
  state.unsubConn?.();
  state.unsubConn = null;
  if (typeof document !== 'undefined') {
    document.removeEventListener('visibilitychange', onVisibility);
  }
  if (typeof window !== 'undefined') {
    window.removeEventListener('focus', onFocus);
  }
  stopActivityTracking();
  state.wasActive = false;
  state.started = false;
}

// Test-only inspection hook.
export const __heartbeatInternals = {
  getLastActivityAt,
  isRunning: () => state.timer !== null,
};
