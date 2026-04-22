package com.chatify.realtime;

import com.chatify.auth.security.JwtService;
import com.chatify.conversation.repository.ConversationParticipantRepository;
import com.chatify.presence.PresenceObservers;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Authenticates STOMP CONNECT frames (JWT in the Authorization header) and
 * gates SUBSCRIBE frames so only current participants can subscribe to
 * /topic/conversation.{id}. /user/queue/* destinations are automatically
 * scoped to the connected Principal.
 */
@Component
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(StompAuthChannelInterceptor.class);
    private static final String BEARER = "Bearer ";
    private static final String CONVERSATION_TOPIC_PREFIX = "/topic/conversation.";
    private static final String PRESENCE_TOPIC_PREFIX = "/topic/presence.";

    private final JwtService jwtService;
    private final ConversationParticipantRepository participantRepository;
    private final PresenceObservers presenceObservers;

    public StompAuthChannelInterceptor(JwtService jwtService,
                                       ConversationParticipantRepository participantRepository,
                                       PresenceObservers presenceObservers) {
        this.jwtService = jwtService;
        this.participantRepository = participantRepository;
        this.presenceObservers = presenceObservers;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) return message;

        switch (accessor.getCommand()) {
            case CONNECT -> authenticate(accessor);
            case SUBSCRIBE -> authorizeSubscribe(accessor);
            default -> { /* no-op */ }
        }
        return message;
    }

    private void authenticate(StompHeaderAccessor accessor) {
        String header = accessor.getFirstNativeHeader("Authorization");
        if (header == null || !header.startsWith(BEARER)) {
            throw new MessagingException("CONNECT requires Authorization: Bearer <jwt>");
        }
        String token = header.substring(BEARER.length());
        try {
            Claims claims = jwtService.parse(token).getPayload();
            UUID userId = UUID.fromString(claims.getSubject());
            String username = claims.get("username", String.class);
            StompPrincipal principal = new StompPrincipal(userId, username);
            accessor.setUser(principal);
            accessor.setLeaveMutable(true);
            log.debug("WebSocket CONNECT authenticated for user={}", username);
        } catch (JwtException | IllegalArgumentException ex) {
            throw new MessagingException("Invalid or expired JWT", ex);
        }
    }

    private void authorizeSubscribe(StompHeaderAccessor accessor) {
        String destination = accessor.getDestination();
        if (destination == null) return;

        if (destination.startsWith(CONVERSATION_TOPIC_PREFIX)) {
            StompPrincipal principal = principalOf(accessor);
            UUID conversationId = parseUuid(destination, CONVERSATION_TOPIC_PREFIX);
            if (!participantRepository.existsMembership(conversationId, principal.userId())) {
                log.debug("SUBSCRIBE denied for user={} on {}", principal.username(), destination);
                throw new MessagingException("Not a member of this conversation");
            }
            return;
        }

        if (destination.startsWith(PRESENCE_TOPIC_PREFIX)) {
            StompPrincipal principal = principalOf(accessor);
            UUID subjectId = parseUuid(destination, PRESENCE_TOPIC_PREFIX);
            if (subjectId.equals(principal.userId())) return; // always allowed to see self
            if (!isObserverOf(principal.userId(), subjectId)) {
                log.debug("Presence SUBSCRIBE denied user={} subject={}", principal.username(), subjectId);
                throw new MessagingException("Not authorized to observe this user's presence");
            }
        }
    }

    private boolean isObserverOf(UUID observerId, UUID subjectId) {
        return presenceObservers.isObserverOf(observerId, subjectId);
    }

    private UUID parseUuid(String destination, String prefix) {
        try {
            return UUID.fromString(destination.substring(prefix.length()));
        } catch (IllegalArgumentException ex) {
            throw new MessagingException("Invalid UUID in subscription: " + destination);
        }
    }

    private static StompPrincipal principalOf(StompHeaderAccessor accessor) {
        if (accessor.getUser() instanceof StompPrincipal p) return p;
        throw new MessagingException("Not authenticated");
    }
}
