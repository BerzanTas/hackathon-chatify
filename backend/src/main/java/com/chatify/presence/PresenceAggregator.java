package com.chatify.presence;

import com.chatify.common.metrics.ChatifyMetrics;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Owns presence state transitions. Two drive paths:
 * <ul>
 *     <li><b>Push</b>: called synchronously from the STOMP heartbeat handler so a
 *         flip to ONLINE fires within the §3.2 &lt;2 s latency budget without
 *         waiting for the next scheduled tick.</li>
 *     <li><b>Decay</b>: the {@code @Scheduled} tick drains the dirty set and
 *         catches transitions caused by the <em>absence</em> of heartbeats —
 *         i.e. ONLINE → AFK once all tabs age past {@code online-threshold},
 *         and any state → OFFLINE once the hash TTL expires.</li>
 * </ul>
 * Both paths share {@link #evaluateAndBroadcast(UUID)} and dedupe via
 * {@code presence:state:{userId}} so the only broadcasts that escape are
 * actual transitions.
 */
@Component
public class PresenceAggregator {

    private static final Logger log = LoggerFactory.getLogger(PresenceAggregator.class);

    private final PresenceStore store;
    private final PresenceBroadcaster broadcaster;
    private final PresenceProperties props;
    private final ChatifyMetrics metrics;
    private final Timer tickTimer;

    public PresenceAggregator(PresenceStore store,
                              PresenceBroadcaster broadcaster,
                              PresenceProperties props,
                              ChatifyMetrics metrics) {
        this.store = store;
        this.broadcaster = broadcaster;
        this.props = props;
        this.metrics = metrics;
        this.tickTimer = metrics.presenceTickTimer();
    }

    @Scheduled(fixedDelayString = "${app.presence.aggregator-interval}")
    public void runTick() {
        try {
            tickTimer.record(this::drainAndPublish);
        } catch (Exception ex) {
            log.error("Presence aggregator tick failed", ex);
        }
    }

    /** Exposed for tests to force a sync tick without waiting on the schedule. */
    public void drainAndPublish() {
        Set<UUID> dirty = store.drainDirty();
        if (dirty.isEmpty()) return;
        for (UUID userId : dirty) {
            evaluateAndBroadcast(userId);
        }
    }

    /**
     * Re-derive the user's state, compare against the last published value,
     * and broadcast only on change. Idempotent — safe to call from both the
     * heartbeat handler and the scheduled tick without producing duplicate
     * broadcasts (the {@code presence:state:{userId}} cache is the dedupe).
     */
    public void evaluateAndBroadcast(UUID userId) {
        PresenceState state = deriveState(userId);
        Optional<PresenceState> last = store.lastPublishedState(userId);
        if (last.isPresent() && last.get() == state) return;
        store.setLastPublishedState(userId, state);
        PresenceState previous = last.orElse(null);
        log.info("Presence transition user={} {} -> {}", userId, previous, state);
        metrics.presenceTransition(previous, state).increment();
        broadcaster.announce(userId, state);
    }

    /**
     * Synchronously compute the current presence state for a user from Redis.
     * Used by the REST snapshot endpoint so observers can seed their UI with
     * the current state at subscribe time, rather than waiting for the next
     * change-triggered broadcast.
     *
     * <p>Per §2.2 of the requirements the state depends on <em>activity</em>,
     * not merely "has a heartbeat arrived". Each tab carries two timestamps:
     * {@code beatAt} (proves the tab is alive — refreshed on every heartbeat,
     * even idle ones) and {@code activeAt} (last user interaction). We derive
     * state purely from {@code activeAt}; {@code beatAt} is only load-bearing
     * for the OFFLINE transition via Redis TTL expiry / explicit disconnect.
     */
    public PresenceState deriveState(UUID userId) {
        Map<String, PresenceStore.TabSnapshot> tabs = store.readTabs(userId);
        if (tabs.isEmpty()) return PresenceState.OFFLINE;
        Instant threshold = Instant.now().minus(props.onlineThreshold());
        boolean anyActive = tabs.values().stream()
                .anyMatch(t -> t.activeAt().isAfter(threshold));
        return anyActive ? PresenceState.ONLINE : PresenceState.AFK;
    }
}
