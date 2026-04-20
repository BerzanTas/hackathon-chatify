package com.chatify.presence;

import com.chatify.presence.dto.PresenceEvent;
import com.chatify.user.User;
import com.chatify.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Publishes presence events to {@code /topic/presence.{subjectUserId}}. The
 * auth interceptor gates subscription to that topic by the observer
 * relationship — you can only subscribe if you share at least one conversation
 * with the subject (extended to "or is a friend" in M7).
 */
@Component
public class PresenceBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(PresenceBroadcaster.class);
    public static final String TOPIC_PREFIX = "/topic/presence.";

    private final SimpMessagingTemplate template;
    private final UserRepository userRepository;
    private final PresenceObservers observers;

    public PresenceBroadcaster(SimpMessagingTemplate template,
                               UserRepository userRepository,
                               PresenceObservers observers) {
        this.template = template;
        this.userRepository = userRepository;
        this.observers = observers;
    }

    public void announce(UUID userId, PresenceState state) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null || user.getDeletedAt() != null) return;

        // Observers are computed only to confirm there is someone who could
        // care; we publish to the per-subject topic regardless. (The topic
        // subscription is guarded by the same observer relationship.)
        Set<UUID> watchers = observers.findObserversOf(userId);
        if (watchers.isEmpty()) return;

        PresenceEvent event = new PresenceEvent(userId, user.getUsername(), state, Instant.now());
        template.convertAndSend(TOPIC_PREFIX + userId, event);
    }
}
