package com.chatify.presence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

/**
 * Defers tab removal on STOMP disconnect so that brief WS blips (network
 * hiccups, SockJS reconnects after tab throttling) don't flip the user to
 * OFFLINE. A matching heartbeat arriving within {@code app.presence.disconnect-grace}
 * cancels the pending removal and the user's state is preserved.
 *
 * <p>Per spec §2.2.3 and §4.3: a user is offline "only when all tabs are
 * closed". This scheduler protects that invariant against transient
 * disconnects without meaningfully delaying the observable OFFLINE state after
 * an actual tab close (grace + one aggregator tick ≈ 5–8 s).
 */
@Component
public class PresenceDisconnectScheduler {

    private static final Logger log = LoggerFactory.getLogger(PresenceDisconnectScheduler.class);

    private final TaskScheduler scheduler;
    private final PresenceStore store;
    private final PresenceProperties props;

    private final Map<TabKey, ScheduledFuture<?>> pending = new ConcurrentHashMap<>();

    public PresenceDisconnectScheduler(@Qualifier("presenceTaskScheduler") TaskScheduler scheduler,
                                       PresenceStore store,
                                       PresenceProperties props) {
        this.scheduler = scheduler;
        this.store = store;
        this.props = props;
    }

    public void scheduleRemoval(UUID userId, String sessionId) {
        TabKey key = new TabKey(userId, sessionId);
        ScheduledFuture<?> future = scheduler.schedule(
                () -> removeIfStillPending(key),
                Instant.now().plus(props.disconnectGrace())
        );
        ScheduledFuture<?> previous = pending.put(key, future);
        if (previous != null) previous.cancel(false);
    }

    public void cancelRemoval(UUID userId, String sessionId) {
        ScheduledFuture<?> future = pending.remove(new TabKey(userId, sessionId));
        if (future != null) future.cancel(false);
    }

    private void removeIfStillPending(TabKey key) {
        // If the future was already cancelled (reconnect won), the entry is gone.
        if (pending.remove(key) == null) return;
        try {
            store.removeTab(key.userId(), key.sessionId());
        } catch (Exception ex) {
            log.warn("Deferred tab removal failed for {}:{} — {}", key.userId(), key.sessionId(), ex.getMessage());
        }
    }

    // Visible for tests.
    int pendingSize() {
        return pending.size();
    }

    private record TabKey(UUID userId, String sessionId) {}
}
