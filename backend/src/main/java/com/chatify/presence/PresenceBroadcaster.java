package com.chatify.presence;

import com.chatify.presence.dto.PresenceEvent;
import com.chatify.user.User;
import com.chatify.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

/**
 * Publishes presence events to {@code /topic/presence.{subjectUserId}}. The
 * auth interceptor gates subscription to that topic by the observer
 * relationship — you can only subscribe if you share at least one conversation
 * with the subject (extended to "or is a friend" in M7), OR you are the
 * subject yourself. We always publish to the per-subject topic; the broker
 * delivers only to current subscribers (which is a subset of authorized
 * observers by construction of the SUBSCRIBE guard).
 */
@Component
public class PresenceBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(PresenceBroadcaster.class);
    public static final String TOPIC_PREFIX = "/topic/presence.";

    private final SimpMessagingTemplate template;
    private final UserRepository userRepository;

    public PresenceBroadcaster(SimpMessagingTemplate template,
                               UserRepository userRepository) {
        this.template = template;
        this.userRepository = userRepository;
    }

    public void announce(UUID userId, PresenceState state) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null || user.getDeletedAt() != null) return;

        // Publish unconditionally. Previously this short-circuited when the
        // set of *other* observers was empty, which broke the self-observation
        // case: a solo user subscribed to their own topic never saw their own
        // state events. The SUBSCRIBE-time auth already restricts who can read
        // the topic, so unconditional publish leaks nothing.
        PresenceEvent event = new PresenceEvent(userId, user.getUsername(), state, Instant.now());
        template.convertAndSend(TOPIC_PREFIX + userId, event);
    }
}
