package com.chatify.presence;

import com.chatify.conversation.repository.ConversationParticipantRepository;
import com.chatify.friendship.repository.FriendshipRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The set of users who are allowed to observe a subject's presence. Per the
 * plan this is (a) anyone sharing a conversation with the subject, and (b)
 * anyone accepted as a friend of the subject. Used both by the STOMP auth
 * interceptor to gate SUBSCRIBE on /topic/presence.{id} and by the broadcaster
 * to decide whether to publish at all.
 *
 * <p>SUBSCRIBE is on a hot path, so {@link #isObserverOf} is backed by a
 * short-TTL in-memory cache. Friendship accepts / unfriends / blocks take
 * effect within {@link #CACHE_TTL} without needing event-based invalidation.
 */
@Component
public class PresenceObservers {

    private static final Duration CACHE_TTL = Duration.ofSeconds(30);
    private static final int CACHE_MAX_ENTRIES = 50_000;

    private final ConversationParticipantRepository participants;
    private final FriendshipRepository friendships;
    private final ConcurrentHashMap<CacheKey, CachedResult> cache = new ConcurrentHashMap<>();

    public PresenceObservers(ConversationParticipantRepository participants,
                             FriendshipRepository friendships) {
        this.participants = participants;
        this.friendships = friendships;
    }

    @Transactional(readOnly = true)
    public Set<UUID> findObserversOf(UUID subjectId) {
        Set<UUID> observers = new HashSet<>(participants.findObserversOf(subjectId));
        observers.addAll(friendships.findAcceptedFriendIds(subjectId));
        observers.remove(subjectId); // defensive
        return observers;
    }

    public boolean isObserverOf(UUID observerId, UUID subjectId) {
        if (observerId.equals(subjectId)) return true;
        CacheKey key = new CacheKey(observerId, subjectId);
        Instant now = Instant.now();
        CachedResult cached = cache.get(key);
        if (cached != null && cached.expiresAt().isAfter(now)) return cached.value();
        boolean result = computeIsObserverOf(observerId, subjectId);
        if (cache.size() > CACHE_MAX_ENTRIES) cache.clear(); // crude bound; 30 s TTL naturally drains
        cache.put(key, new CachedResult(result, now.plus(CACHE_TTL)));
        return result;
    }

    @Transactional(readOnly = true)
    protected boolean computeIsObserverOf(UUID observerId, UUID subjectId) {
        List<UUID> sharedConvs = participants.findObserversOf(subjectId);
        if (sharedConvs.contains(observerId)) return true;
        return friendships.findAcceptedFriendIds(subjectId).contains(observerId);
    }

    /** Visible for tests. */
    void clearCache() {
        cache.clear();
    }

    private record CacheKey(UUID observerId, UUID subjectId) {}
    private record CachedResult(boolean value, Instant expiresAt) {}
}
