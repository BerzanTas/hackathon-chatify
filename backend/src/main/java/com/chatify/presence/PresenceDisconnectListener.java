package com.chatify.presence;

import com.chatify.realtime.StompPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.security.Principal;

/**
 * Drops the tab entry from Redis when a STOMP session ends so the aggregator
 * can flip the user to OFFLINE on its next tick (or AFK if other tabs remain).
 */
@Component
public class PresenceDisconnectListener {

    private static final Logger log = LoggerFactory.getLogger(PresenceDisconnectListener.class);

    private final PresenceStore store;

    public PresenceDisconnectListener(PresenceStore store) {
        this.store = store;
    }

    @EventListener
    public void onDisconnect(SessionDisconnectEvent event) {
        Principal user = event.getUser();
        if (!(user instanceof StompPrincipal principal)) return;
        String sessionId = event.getSessionId();
        if (sessionId == null) return;
        try {
            store.removeTab(principal.userId(), sessionId);
        } catch (Exception ex) {
            log.warn("Disconnect cleanup failed for {}: {}", principal.username(), ex.getMessage());
        }
    }
}
