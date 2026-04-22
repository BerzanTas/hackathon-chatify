package com.chatify.presence;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit-level coverage of the atomic-heartbeat delegation. The 0→1-tab
 * state-key invalidation, prior-{@code activeAt} preservation, and dirty-set
 * wiring all live inside the Lua script {@code presence/heartbeat.lua}; the
 * end-to-end semantics (refresh rebroadcast, flicker suppression, AFK decay
 * etc.) are covered in {@link PresenceIT}.
 */
class PresenceStoreHeartbeatTest {

    private StringRedisTemplate template;
    private PresenceStore store;

    private final UUID user = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    @BeforeEach
    void setUp() {
        template = mock(StringRedisTemplate.class);
        PresenceProperties props = new PresenceProperties(
                Duration.ofSeconds(60),
                Duration.ofSeconds(90),
                Duration.ofSeconds(1),
                Duration.ofSeconds(3)
        );
        store = new PresenceStore(template, props);
    }

    @Test
    @SuppressWarnings("unchecked")
    void heartbeatDelegatesToLuaScriptWithExpectedKeysAndActiveFlag() {
        when(template.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any()))
                .thenReturn(0L);

        long prior = store.recordHeartbeat(user, "sess-A", true);

        assertThat(prior).isZero();

        ArgumentCaptor<List<String>> keysCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<Object> argv = ArgumentCaptor.forClass(Object.class);
        verify(template).execute(
                any(RedisScript.class),
                keysCaptor.capture(),
                argv.capture(), argv.capture(), argv.capture(), argv.capture(), argv.capture()
        );
        assertThat(keysCaptor.getValue()).containsExactly(
                "presence:user:" + user,
                "presence:dirty",
                "presence:state:" + user
        );
        List<Object> values = argv.getAllValues();
        // tabId, now, ttl, userId, active
        assertThat(values.get(0)).isEqualTo("sess-A");
        // now is seconds-since-epoch — sanity-check the magnitude rather than
        // the exact value so the test isn't timing-brittle.
        assertThat(Long.parseLong(values.get(1).toString()))
                .isGreaterThan(Instant.now().getEpochSecond() - 5);
        assertThat(values.get(2)).isEqualTo("90"); // tab-ttl seconds
        assertThat(values.get(3)).isEqualTo(user.toString());
        assertThat(values.get(4)).isEqualTo("1"); // active=true
    }

    @Test
    @SuppressWarnings("unchecked")
    void inactiveHeartbeatPassesZeroForActiveFlag() {
        when(template.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any()))
                .thenReturn(0L);

        store.recordHeartbeat(user, "sess-A", false);

        ArgumentCaptor<Object> argv = ArgumentCaptor.forClass(Object.class);
        verify(template).execute(
                any(RedisScript.class),
                anyList(),
                argv.capture(), argv.capture(), argv.capture(), argv.capture(), argv.capture()
        );
        assertThat(argv.getAllValues().get(4)).isEqualTo("0"); // active=false
    }

    @Test
    @SuppressWarnings("unchecked")
    void priorTabCountIsPropagatedFromScript() {
        when(template.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any()))
                .thenReturn(2L);

        long prior = store.recordHeartbeat(user, "sess-A", true);

        assertThat(prior).isEqualTo(2L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void nullScriptResultCoalescesToZero() {
        when(template.execute(any(RedisScript.class), anyList(), any(), any(), any(), any(), any()))
                .thenReturn(null);

        long prior = store.recordHeartbeat(user, "sess-A", true);

        assertThat(prior).isZero();
    }

    // -------- TabSnapshot parser --------

    @Test
    void parseTabValueAcceptsNewFormat() {
        PresenceStore.TabSnapshot snap = PresenceStore.parseTabValue("100:200");
        assertThat(snap).isNotNull();
        assertThat(snap.beatAt()).isEqualTo(Instant.ofEpochSecond(100));
        assertThat(snap.activeAt()).isEqualTo(Instant.ofEpochSecond(200));
    }

    @Test
    void parseTabValueTreatsLegacySingleNumberAsBothTimestamps() {
        // Preserves backward-compat if a rolling deploy finds leftover legacy
        // entries in Redis; they parse as "beat == active" → the same ONLINE/AFK
        // behaviour the old code would have produced.
        PresenceStore.TabSnapshot snap = PresenceStore.parseTabValue("1234");
        assertThat(snap).isNotNull();
        assertThat(snap.beatAt()).isEqualTo(Instant.ofEpochSecond(1234));
        assertThat(snap.activeAt()).isEqualTo(Instant.ofEpochSecond(1234));
    }

    @Test
    void parseTabValueReturnsNullOnMalformedInput() {
        assertThat(PresenceStore.parseTabValue(null)).isNull();
        assertThat(PresenceStore.parseTabValue("")).isNull();
        assertThat(PresenceStore.parseTabValue("not-a-number")).isNull();
        assertThat(PresenceStore.parseTabValue("100:not-a-number")).isNull();
    }
}
