package com.chatify.presence;

import com.chatify.realtime.StompPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.stereotype.Controller;

import java.security.Principal;

/**
 * Clients send STOMP SEND frames to {@code /app/presence.heartbeat} per tab,
 * throttled to one per ~20 s. The server stamps the current time for that
 * tab's entry in Redis; state evaluation happens in PresenceAggregator.
 */
@Controller
public class PresenceStompHandler {

    private static final Logger log = LoggerFactory.getLogger(PresenceStompHandler.class);

    private final PresenceStore store;

    public PresenceStompHandler(PresenceStore store) {
        this.store = store;
    }

    @MessageMapping("/presence.heartbeat")
    public void heartbeat(SimpMessageHeaderAccessor accessor) {
        Principal user = accessor.getUser();
        if (!(user instanceof StompPrincipal principal)) return;
        String sessionId = accessor.getSessionId();
        if (sessionId == null) return;
        try {
            store.recordHeartbeat(principal.userId(), sessionId);
        } catch (Exception ex) {
            log.warn("Heartbeat failed for {}: {}", principal.username(), ex.getMessage());
        }
    }
}
