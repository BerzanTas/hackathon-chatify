package com.chatify.presence;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Exercises the grace-period behavior added to avoid flicker on transient WS
 * disconnects (§2.2.3: OFFLINE only when *all tabs* are closed — not on every
 * network blip).
 */
class PresenceDisconnectSchedulerTest {

    private ThreadPoolTaskScheduler scheduler;
    private PresenceStore store;
    private PresenceDisconnectScheduler subject;

    @BeforeEach
    void setUp() {
        scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.initialize();
        store = mock(PresenceStore.class);

        PresenceProperties props = new PresenceProperties(
                Duration.ofSeconds(60),
                Duration.ofSeconds(90),
                Duration.ofSeconds(5),
                // Short grace so the test doesn't hang
                Duration.ofMillis(200)
        );
        subject = new PresenceDisconnectScheduler(scheduler, store, props);
    }

    @AfterEach
    void tearDown() {
        scheduler.shutdown();
    }

    @Test
    void removeIsDeferredUntilGraceExpires() {
        UUID user = UUID.randomUUID();
        subject.scheduleRemoval(user, "sess-1");

        // Immediately after schedule, store must not have been touched.
        verify(store, never()).removeTab(user, "sess-1");

        // After the grace period, removal happens on the scheduler's thread.
        verify(store, timeout(1_000).times(1)).removeTab(user, "sess-1");
        assertThat(subject.pendingSize()).isZero();
    }

    @Test
    void cancelPreventsRemoval() throws InterruptedException {
        UUID user = UUID.randomUUID();
        subject.scheduleRemoval(user, "sess-1");
        subject.cancelRemoval(user, "sess-1");

        // Wait past the grace window and verify nothing was removed.
        Thread.sleep(500);
        verify(store, never()).removeTab(user, "sess-1");
        assertThat(subject.pendingSize()).isZero();
    }

    @Test
    void reschedulingReplacesPriorPendingFuture() {
        UUID user = UUID.randomUUID();
        // Two disconnects without an intervening cancel (shouldn't happen in
        // practice but defend against it): the second schedule replaces the
        // first. Net effect: removal happens once.
        subject.scheduleRemoval(user, "sess-1");
        subject.scheduleRemoval(user, "sess-1");

        verify(store, timeout(1_000).times(1)).removeTab(user, "sess-1");
        ArgumentCaptor<UUID> uid = ArgumentCaptor.forClass(UUID.class);
        verify(store, times(1)).removeTab(uid.capture(), ArgumentCaptor.forClass(String.class).capture());
        assertThat(uid.getValue()).isEqualTo(user);
    }
}
