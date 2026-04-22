package com.chatify.common.metrics;

import com.chatify.presence.PresenceState;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.user.SimpUserRegistry;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Custom Micrometer meters for M8. Emits:
 * <ul>
 *     <li>{@code chatify.messages.sent} — counter, persisted-message rate per kind</li>
 *     <li>{@code chatify.presence.tick} — timer, aggregator loop latency</li>
 *     <li>{@code chatify.presence.transitions} — counter per (from,to) transition,
 *         flicker detector for dashboards</li>
 *     <li>{@code chatify.ws.connections} — gauge, live STOMP users (from {@link SimpUserRegistry})</li>
 * </ul>
 * The {@code chatify.ratelimit.denied}, {@code chatify.files.cleanup.*} counters
 * are registered inline by their respective components.
 */
@Configuration
public class ChatifyMetrics {

    private final MeterRegistry registry;
    private final AtomicInteger wsConnections = new AtomicInteger();

    public ChatifyMetrics(MeterRegistry registry, SimpUserRegistry userRegistry) {
        this.registry = registry;
        Gauge.builder("chatify.ws.connections", userRegistry, SimpUserRegistry::getUserCount)
                .description("Currently-connected WebSocket users (distinct principals)")
                .register(registry);
    }

    public Counter messageCounter(String kind) {
        return Counter.builder("chatify.messages.sent")
                .description("Messages persisted and broadcast")
                .tag("kind", kind.toLowerCase())
                .register(registry);
    }

    public Timer presenceTickTimer() {
        return Timer.builder("chatify.presence.tick")
                .description("Presence aggregator tick duration")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);
    }

    public Counter presenceTransition(PresenceState from, PresenceState to) {
        return Counter.builder("chatify.presence.transitions")
                .description("Presence state transitions observed at broadcast time")
                .tag("from", from == null ? "NONE" : from.name())
                .tag("to", to == null ? "NONE" : to.name())
                .register(registry);
    }

    public int wsConnectionCount() {
        return wsConnections.get();
    }
}
