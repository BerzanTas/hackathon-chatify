package com.chatify.presence;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Redis operations backing per-tab presence. Model:
 * <ul>
 *     <li>{@code presence:user:{userId}} — hash of tab-id → {@code "beatAt:activeAt"}
 *         (two epoch-second timestamps). {@code beatAt} proves the tab is alive and
 *         refreshes on every heartbeat; {@code activeAt} only advances when the
 *         user actually interacted with this tab.</li>
 *     <li>{@code presence:dirty} — set of userIds whose state may need re-evaluation</li>
 *     <li>{@code presence:state:{userId}} — last published state, used to skip no-op broadcasts</li>
 * </ul>
 * Hash keys carry a TTL equal to {@code app.presence.tab-ttl}; once no heartbeats
 * arrive for longer than that (e.g. network drop, tab discarded by the browser),
 * Redis deletes the key and the user becomes OFFLINE. In the normal flow where
 * the tab just goes idle the frontend still sends {@code active=0} beats, so the
 * hash is kept alive and the user stays AFK indefinitely — matching §5 of the
 * requirements ("a user is considered offline only when they have no open
 * browser tabs with the application").
 */
@Component
public class PresenceStore {

    private static final String USER_PREFIX = "presence:user:";
    private static final String DIRTY_SET = "presence:dirty";
    private static final String STATE_PREFIX = "presence:state:";

    private final StringRedisTemplate redis;
    private final Duration tabTtl;
    private final RedisScript<Long> heartbeatScript;

    public PresenceStore(StringRedisTemplate redis, PresenceProperties props) {
        this.redis = redis;
        this.tabTtl = props.tabTtl();
        DefaultRedisScript<Long> s = new DefaultRedisScript<>();
        s.setResultType(Long.class);
        s.setLocation(new ClassPathResource("presence/heartbeat.lua"));
        this.heartbeatScript = s;
    }

    /**
     * Atomically records a heartbeat for the given tab. The new-session check,
     * stale-state invalidation, prior-activeAt read, tab write, TTL bump and
     * dirty-set add are collapsed into a single Redis round-trip via a Lua
     * script, so no aggregator tick or concurrent disconnect can observe a
     * partial state.
     *
     * @param active {@code true} if the user interacted with this tab within
     *               the last {@code onlineThreshold}. {@code false} beats keep
     *               the tab alive (for AFK/OFFLINE distinction) but do not
     *               refresh {@code activeAt}.
     * @return {@code 1} if this was a brand-new tab id (fresh session or page
     *         refresh); {@code 0} otherwise.
     */
    public long recordHeartbeat(UUID userId, String tabId, boolean active) {
        List<String> keys = List.of(
                USER_PREFIX + userId,
                DIRTY_SET,
                STATE_PREFIX + userId
        );
        Long prior = redis.execute(
                heartbeatScript,
                keys,
                tabId,
                Long.toString(Instant.now().getEpochSecond()),
                Long.toString(tabTtl.getSeconds()),
                userId.toString(),
                active ? "1" : "0"
        );
        return prior == null ? 0L : prior;
    }

    public void removeTab(UUID userId, String tabId) {
        String key = USER_PREFIX + userId;
        redis.opsForHash().delete(key, tabId);
        markDirty(userId);
    }

    /**
     * Reads every tab entry for the user and returns their {@link TabSnapshot}s.
     * Tolerates the legacy single-number value format by treating it as
     * {@code beatAt == activeAt} — this lets a running cluster upgrade without
     * having to flush Redis first.
     */
    public Map<String, TabSnapshot> readTabs(UUID userId) {
        String key = USER_PREFIX + userId;
        Map<Object, Object> raw = redis.opsForHash().entries(key);
        if (raw.isEmpty()) return Map.of();
        Map<String, TabSnapshot> out = new HashMap<>(raw.size());
        for (Map.Entry<Object, Object> e : raw.entrySet()) {
            TabSnapshot parsed = parseTabValue(e.getValue().toString());
            if (parsed != null) {
                out.put(e.getKey().toString(), parsed);
            }
        }
        return out;
    }

    static TabSnapshot parseTabValue(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        int colon = raw.indexOf(':');
        try {
            if (colon < 0) {
                long both = Long.parseLong(raw);
                Instant t = Instant.ofEpochSecond(both);
                return new TabSnapshot(t, t);
            }
            long beat = Long.parseLong(raw.substring(0, colon));
            long active = Long.parseLong(raw.substring(colon + 1));
            return new TabSnapshot(Instant.ofEpochSecond(beat), Instant.ofEpochSecond(active));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public Set<UUID> drainDirty() {
        Set<String> members = redis.opsForSet().members(DIRTY_SET);
        redis.delete(DIRTY_SET);
        if (members == null || members.isEmpty()) return Set.of();
        return members.stream()
                .map(id -> {
                    try { return UUID.fromString(id); }
                    catch (IllegalArgumentException e) { return null; }
                })
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
    }

    public Optional<PresenceState> lastPublishedState(UUID userId) {
        String raw = redis.opsForValue().get(STATE_PREFIX + userId);
        if (raw == null) return Optional.empty();
        try { return Optional.of(PresenceState.valueOf(raw)); }
        catch (IllegalArgumentException e) { return Optional.empty(); }
    }

    public void setLastPublishedState(UUID userId, PresenceState state) {
        redis.opsForValue().set(STATE_PREFIX + userId, state.name(), Duration.ofDays(1));
    }

    public void markDirty(UUID userId) {
        redis.opsForSet().add(DIRTY_SET, userId.toString());
    }

    /**
     * A tab's two timestamps. {@code beatAt} proves the tab is alive (refreshed
     * on every heartbeat, even idle ones). {@code activeAt} is the last moment
     * the user interacted with this tab; it drives the ONLINE/AFK split.
     */
    public record TabSnapshot(Instant beatAt, Instant activeAt) {}
}
