package com.chatify.presence;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Redis operations backing per-tab presence. Model:
 * <ul>
 *     <li>{@code presence:user:{userId}} — hash of tab-id → last-heartbeat-epoch-sec</li>
 *     <li>{@code presence:dirty} — set of userIds whose state may need re-evaluation</li>
 *     <li>{@code presence:state:{userId}} — last published state, used to skip no-op broadcasts</li>
 * </ul>
 * Hash keys carry a TTL equal to {@code app.presence.tab-ttl}; once no heartbeats
 * arrive for longer than that, Redis deletes the key and the user becomes OFFLINE.
 */
@Component
public class PresenceStore {

    private static final String USER_PREFIX = "presence:user:";
    private static final String DIRTY_SET = "presence:dirty";
    private static final String STATE_PREFIX = "presence:state:";

    private final StringRedisTemplate redis;
    private final Duration tabTtl;

    public PresenceStore(StringRedisTemplate redis, PresenceProperties props) {
        this.redis = redis;
        this.tabTtl = props.tabTtl();
    }

    public void recordHeartbeat(UUID userId, String tabId) {
        String key = USER_PREFIX + userId;
        redis.opsForHash().put(key, tabId, Long.toString(Instant.now().getEpochSecond()));
        redis.expire(key, tabTtl);
        markDirty(userId);
    }

    public void removeTab(UUID userId, String tabId) {
        String key = USER_PREFIX + userId;
        redis.opsForHash().delete(key, tabId);
        markDirty(userId);
    }

    public Map<String, Instant> readTabs(UUID userId) {
        String key = USER_PREFIX + userId;
        Map<Object, Object> raw = redis.opsForHash().entries(key);
        if (raw.isEmpty()) return Map.of();
        Map<String, Instant> out = new HashMap<>(raw.size());
        for (Map.Entry<Object, Object> e : raw.entrySet()) {
            try {
                out.put(e.getKey().toString(), Instant.ofEpochSecond(Long.parseLong(e.getValue().toString())));
            } catch (NumberFormatException ignored) { /* skip corrupt */ }
        }
        return out;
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
}
