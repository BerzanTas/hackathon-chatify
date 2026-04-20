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
 * Periodically drains the dirty set, re-derives presence state for each changed
 * user, and hands it to the broadcaster when it differs from what was last
 * published. Runs every {@code app.presence.aggregator-interval} (default 5s).
 */
@Component
public class PresenceAggregator {

    private static final Logger log = LoggerFactory.getLogger(PresenceAggregator.class);

    private final PresenceStore store;
    private final PresenceBroadcaster broadcaster;
    private final PresenceProperties props;
    private final Timer tickTimer;

    public PresenceAggregator(PresenceStore store,
                              PresenceBroadcaster broadcaster,
                              PresenceProperties props,
                              ChatifyMetrics metrics) {
        this.store = store;
        this.broadcaster = broadcaster;
        this.props = props;
        this.tickTimer = metrics.presenceTickTimer();
    }

    @Scheduled(fixedDelayString = "${app.presence.aggregator-interval}")
    public void runTick() {
        try {
            tickTimer.record(this::drainAndPublish);
        } catch (Exception ex) {
            log.warn("Presence aggregator tick failed: {}", ex.getMessage());
        }
    }

    /**
     * Exposed for tests to force a sync tick without waiting on the schedule.
     */
    public void drainAndPublish() {
        Set<UUID> dirty = store.drainDirty();
        if (dirty.isEmpty()) return;
        for (UUID userId : dirty) {
            PresenceState state = deriveState(userId);
            Optional<PresenceState> last = store.lastPublishedState(userId);
            if (last.isPresent() && last.get() == state) continue;
            store.setLastPublishedState(userId, state);
            broadcaster.announce(userId, state);
        }
    }

    private PresenceState deriveState(UUID userId) {
        Map<String, Instant> tabs = store.readTabs(userId);
        if (tabs.isEmpty()) return PresenceState.OFFLINE;
        Instant threshold = Instant.now().minus(props.onlineThreshold());
        boolean anyRecent = tabs.values().stream().anyMatch(ts -> ts.isAfter(threshold));
        return anyRecent ? PresenceState.ONLINE : PresenceState.AFK;
    }
}
