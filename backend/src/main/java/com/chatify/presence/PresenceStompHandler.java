package com.chatify.presence;

import com.chatify.realtime.StompPrincipal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.stereotype.Controller;

import java.security.Principal;

/**
 * Clients send STOMP SEND frames to {@code /app/presence.heartbeat} per tab on
 * a ~20 s cadence, regardless of activity — the beat proves the tab is still
 * alive (so the backend doesn't wrongly flip an idle-but-open tab to OFFLINE,
 * per §2.2.3 / §5). The payload JSON carries {@code "active": true|false}
 * indicating whether the user interacted with this tab within the last
 * {@code onlineThreshold}; that flag is what drives the ONLINE vs AFK split.
 *
 * <p>The server stamps both timestamps for that tab's entry in Redis and
 * immediately re-evaluates presence state so a flip to ONLINE fires within
 * the §3.2 &lt;2 s budget without waiting for the next aggregator tick.
 */
@Controller
public class PresenceStompHandler {

    private static final Logger log = LoggerFactory.getLogger(PresenceStompHandler.class);

    private final PresenceStore store;
    private final PresenceDisconnectScheduler disconnectScheduler;
    private final PresenceAggregator aggregator;
    private final ObjectMapper objectMapper;

    public PresenceStompHandler(PresenceStore store,
                                PresenceDisconnectScheduler disconnectScheduler,
                                PresenceAggregator aggregator,
                                ObjectMapper objectMapper) {
        this.store = store;
        this.disconnectScheduler = disconnectScheduler;
        this.aggregator = aggregator;
        this.objectMapper = objectMapper;
    }

    @MessageMapping("/presence.heartbeat")
    public void heartbeat(@Payload(required = false) byte[] body, SimpMessageHeaderAccessor accessor) {
        Principal user = accessor.getUser();
        if (!(user instanceof StompPrincipal principal)) return;
        String sessionId = accessor.getSessionId();
        if (sessionId == null) return;
        boolean active = parseActive(body);
        try {
            // Ordering matters: clear any pending grace-window removal *before*
            // writing the fresh timestamp, so a tick-vs-heartbeat race never
            // leaves us with a removed tab after the user actually beat.
            disconnectScheduler.cancelRemoval(principal.userId(), sessionId);
            store.recordHeartbeat(principal.userId(), sessionId, active);
            // Push on heartbeat: flip to ONLINE reaches observers immediately,
            // without waiting for the next aggregator tick. Dedupe via the
            // state cache keeps this from double-broadcasting with the tick.
            aggregator.evaluateAndBroadcast(principal.userId());
        } catch (Exception ex) {
            log.warn("Heartbeat failed for {}: {}", principal.username(), ex.getMessage());
        }
    }

    /**
     * Tolerant payload parsing: missing body, empty body, missing key, or malformed
     * JSON all default to {@code true}. Defaulting to active matches the legacy
     * frontend semantics (every beat was a "user is here right now" signal) so a
     * mixed-version deploy doesn't silently pin everyone at AFK.
     */
    private boolean parseActive(byte[] body) {
        if (body == null || body.length == 0) return true;
        try {
            JsonNode node = objectMapper.readTree(body);
            JsonNode activeNode = node.get("active");
            if (activeNode == null || activeNode.isNull()) return true;
            return activeNode.asBoolean(true);
        } catch (Exception ex) {
            return true;
        }
    }
}
