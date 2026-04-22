package com.chatify.presence;

import com.chatify.common.metrics.ChatifyMetrics;
import com.chatify.presence.PresenceStore.TabSnapshot;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.user.SimpUserRegistry;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure-unit coverage of the ONLINE/AFK/OFFLINE derivation logic and the
 * push-on-heartbeat {@code evaluateAndBroadcast} path. Derivation is driven
 * purely by each tab's {@code activeAt}; {@code beatAt} is the "proof of
 * life" signal that stops a tab hash from TTL-expiring while the user is
 * idle — §5 of the spec requires AFK to hold indefinitely as long as a tab
 * is open, and §2.2.2 requires the ONLINE/AFK split to fall on the 1-minute
 * interaction boundary.
 */
class PresenceAggregatorDeriveStateTest {

    private PresenceStore store;
    private PresenceBroadcaster broadcaster;
    private PresenceAggregator aggregator;
    private final UUID user = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        store = mock(PresenceStore.class);
        broadcaster = mock(PresenceBroadcaster.class);
        PresenceProperties props = new PresenceProperties(
                Duration.ofSeconds(60),
                Duration.ofSeconds(90),
                Duration.ofSeconds(1),
                Duration.ofSeconds(3)
        );
        ChatifyMetrics metrics = new ChatifyMetrics(new SimpleMeterRegistry(), mock(SimpUserRegistry.class));
        aggregator = new PresenceAggregator(store, broadcaster, props, metrics);
    }

    /** Shorthand for a tab that was beaten + active at the same instant. */
    private static TabSnapshot tab(Instant t) {
        return new TabSnapshot(t, t);
    }

    @Test
    void offlineWhenNoTabs() {
        when(store.readTabs(any())).thenReturn(Map.of());
        assertThat(aggregator.deriveState(user)).isEqualTo(PresenceState.OFFLINE);
    }

    @Test
    void onlineWhenAnyTabIsFreshWithinThreshold() {
        Instant now = Instant.now();
        when(store.readTabs(any())).thenReturn(Map.of(
                "tabA", tab(now.minusSeconds(10))
        ));
        assertThat(aggregator.deriveState(user)).isEqualTo(PresenceState.ONLINE);
    }

    @Test
    void afkWhenAllTabsAreStale() {
        Instant now = Instant.now();
        when(store.readTabs(any())).thenReturn(Map.of(
                "tabA", tab(now.minusSeconds(120)),
                "tabB", tab(now.minusSeconds(90))
        ));
        assertThat(aggregator.deriveState(user)).isEqualTo(PresenceState.AFK);
    }

    @Test
    void multiTabStaysOnlineIfAnyTabIsFresh() {
        Instant now = Instant.now();
        when(store.readTabs(any())).thenReturn(Map.of(
                "tabA", tab(now.minusSeconds(200)), // idle tab
                "tabB", tab(now.minusSeconds(5))    // active tab — wins
        ));
        assertThat(aggregator.deriveState(user)).isEqualTo(PresenceState.ONLINE);
    }

    @Test
    void thresholdBoundaryIsExclusive() {
        // A timestamp exactly at `now - 60s` is NOT within a strictly-after
        // check; 59s must be ONLINE and 61s must be AFK.
        Instant now = Instant.now();
        when(store.readTabs(any())).thenReturn(Map.of("t", tab(now.minusSeconds(59))));
        assertThat(aggregator.deriveState(user)).isEqualTo(PresenceState.ONLINE);

        when(store.readTabs(any())).thenReturn(Map.of("t", tab(now.minusSeconds(61))));
        assertThat(aggregator.deriveState(user)).isEqualTo(PresenceState.AFK);
    }

    /**
     * The new AFK invariant that the refactor enables: a tab can keep beating
     * forever (proving it's open → NOT offline) while the user sits idle. The
     * beat is fresh but {@code activeAt} is stale, so the derived state is AFK.
     * Before this fix the frontend stopped sending beats when idle and the
     * tab's entry would TTL-expire straight to OFFLINE — AFK never surfaced.
     */
    @Test
    void freshBeatWithStaleActiveIsAfk() {
        Instant now = Instant.now();
        when(store.readTabs(any())).thenReturn(Map.of(
                "tabA", new TabSnapshot(now.minusSeconds(1), now.minusSeconds(120))
        ));
        assertThat(aggregator.deriveState(user)).isEqualTo(PresenceState.AFK);
    }

    /**
     * Complement of the above: if any tab is freshly active even while other
     * tabs have stale activity, the user is ONLINE — §2.2.3 "if the user is
     * active in at least one tab, they appear as online".
     */
    @Test
    void multiTabOnlineIfAnyActiveIsFreshEvenWhenOthersAreIdle() {
        Instant now = Instant.now();
        when(store.readTabs(any())).thenReturn(Map.of(
                "idleTab", new TabSnapshot(now.minusSeconds(1), now.minusSeconds(300)),
                "freshTab", new TabSnapshot(now.minusSeconds(1), now.minusSeconds(2))
        ));
        assertThat(aggregator.deriveState(user)).isEqualTo(PresenceState.ONLINE);
    }

    // -------- evaluateAndBroadcast (push-on-heartbeat path) --------

    @Test
    void evaluateAndBroadcastFiresOnFirstOnlineTransition() {
        // First heartbeat: tabs have a fresh entry, no prior published state.
        when(store.readTabs(any())).thenReturn(Map.of("tabA", tab(Instant.now().minusSeconds(1))));
        when(store.lastPublishedState(user)).thenReturn(Optional.empty());

        aggregator.evaluateAndBroadcast(user);

        verify(store).setLastPublishedState(user, PresenceState.ONLINE);
        verify(broadcaster).announce(user, PresenceState.ONLINE);
    }

    @Test
    void evaluateAndBroadcastDedupesWhenStateUnchanged() {
        when(store.readTabs(any())).thenReturn(Map.of("tabA", tab(Instant.now().minusSeconds(1))));
        when(store.lastPublishedState(user)).thenReturn(Optional.of(PresenceState.ONLINE));

        aggregator.evaluateAndBroadcast(user);

        verify(store, never()).setLastPublishedState(any(), any());
        verify(broadcaster, never()).announce(any(), any());
    }

    @Test
    void evaluateAndBroadcastFiresOnAfkToOnlineFlip() {
        // User was AFK in the cache; a fresh heartbeat arrives, flip to ONLINE.
        when(store.readTabs(any())).thenReturn(Map.of("tabA", tab(Instant.now().minusSeconds(1))));
        when(store.lastPublishedState(user)).thenReturn(Optional.of(PresenceState.AFK));

        aggregator.evaluateAndBroadcast(user);

        verify(store).setLastPublishedState(eq(user), eq(PresenceState.ONLINE));
        verify(broadcaster, times(1)).announce(user, PresenceState.ONLINE);
    }

    @Test
    void evaluateAndBroadcastFiresOnOnlineToAfkFlipWhenActivityGoesStale() {
        // The new path that the refactor makes reachable: a tab still beats
        // (proving alive) but the user's activity has aged out → AFK.
        Instant now = Instant.now();
        when(store.readTabs(any())).thenReturn(Map.of(
                "tabA", new TabSnapshot(now.minusSeconds(1), now.minusSeconds(120))
        ));
        when(store.lastPublishedState(user)).thenReturn(Optional.of(PresenceState.ONLINE));

        aggregator.evaluateAndBroadcast(user);

        verify(store).setLastPublishedState(user, PresenceState.AFK);
        verify(broadcaster).announce(user, PresenceState.AFK);
    }

    @Test
    void drainAndPublishCallsEvaluateForEachDirtyUser() {
        UUID other = UUID.randomUUID();
        when(store.drainDirty()).thenReturn(java.util.Set.of(user, other));
        when(store.readTabs(user)).thenReturn(Map.of("tabA", tab(Instant.now().minusSeconds(1))));
        when(store.readTabs(other)).thenReturn(Map.of()); // offline
        when(store.lastPublishedState(any())).thenReturn(Optional.empty());

        aggregator.drainAndPublish();

        verify(broadcaster).announce(user, PresenceState.ONLINE);
        verify(broadcaster).announce(other, PresenceState.OFFLINE);
    }
}
