package com.chatify.presence;

import com.chatify.realtime.StompPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.security.Principal;

/**
 * Schedules (rather than immediately performs) the tab-entry removal from
 * Redis when a STOMP session ends. This gives transient WS disconnects a
 * grace window to reconnect — see {@link PresenceDisconnectScheduler}. After
 * the grace expires, the aggregator's next tick flips the user to AFK or
 * OFFLINE as appropriate.
 */
@Component
public class PresenceDisconnectListener {

    private static final Logger log = LoggerFactory.getLogger(PresenceDisconnectListener.class);

    private final PresenceDisconnectScheduler scheduler;

    public PresenceDisconnectListener(PresenceDisconnectScheduler scheduler) {
        this.scheduler = scheduler;
    }

    @EventListener
    public void onDisconnect(SessionDisconnectEvent event) {
        Principal user = event.getUser();
        if (!(user instanceof StompPrincipal principal)) return;
        String sessionId = event.getSessionId();
        if (sessionId == null) return;
        try {
            scheduler.scheduleRemoval(principal.userId(), sessionId);
        } catch (Exception ex) {
            log.warn("Disconnect schedule failed for {}: {}", principal.username(), ex.getMessage());
        }
    }
}
