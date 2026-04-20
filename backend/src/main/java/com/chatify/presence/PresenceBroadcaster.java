package com.chatify.presence;

import com.chatify.conversation.repository.ConversationParticipantRepository;
import com.chatify.presence.dto.PresenceEvent;
import com.chatify.user.User;
import com.chatify.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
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
    private final ConversationParticipantRepository participantRepository;

    public PresenceBroadcaster(SimpMessagingTemplate template,
                               UserRepository userRepository,
                               ConversationParticipantRepository participantRepository) {
        this.template = template;
        this.userRepository = userRepository;
        this.participantRepository = participantRepository;
    }

    public void announce(UUID userId, PresenceState state) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null || user.getDeletedAt() != null) return;

        // Observers are computed only to confirm there is someone who could
        // care; we publish to the per-subject topic regardless. (The topic
        // subscription is guarded by the same observer relationship.)
        List<UUID> observers = participantRepository.findObserversOf(userId);
        if (observers.isEmpty()) return;

        PresenceEvent event = new PresenceEvent(userId, user.getUsername(), state, Instant.now());
        template.convertAndSend(TOPIC_PREFIX + userId, event);
    }
}
