package com.chatify.common.ratelimit;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * In-memory token-bucket limiter, one bucket per (rule, subject) pair.
 * Hackathon deployment is a single backend instance so this is pragmatic;
 * for horizontal scale-out, swap the cache for a {@code bucket4j-redis}
 * ProxyManager keyed on the same string.
 */
@Component
@EnableConfigurationProperties(RateLimitProperties.class)
public class RateLimiter {

    public enum Rule {
        AUTH_IP,
        RESET_IP,
        MESSAGE_USER
    }

    private final ConcurrentMap<String, Bucket> cache = new ConcurrentHashMap<>();
    private final RateLimitProperties props;
    private final Counter denials;

    public RateLimiter(RateLimitProperties props, MeterRegistry meters) {
        this.props = props;
        this.denials = Counter.builder("chatify.ratelimit.denied")
                .description("Requests rejected with 429 by the rate limiter")
                .register(meters);
    }

    public Outcome tryAcquire(Rule rule, String subject) {
        if (!props.enabled()) return Outcome.allowed();
        Bucket bucket = cache.computeIfAbsent(rule.name() + "|" + subject, k -> build(rule));
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) return Outcome.allowed();
        denials.increment();
        long retrySeconds = Math.max(1L, probe.getNanosToWaitForRefill() / 1_000_000_000L);
        return Outcome.denied(retrySeconds);
    }

    /**
     * Test-only helper to wipe buckets between cases.
     */
    public void reset() {
        cache.clear();
    }

    private Bucket build(Rule rule) {
        return switch (rule) {
            case AUTH_IP -> newBucket(props.authIpCapacity(), props.authIpWindow());
            case RESET_IP -> newBucket(props.resetIpCapacity(), props.resetIpWindow());
            case MESSAGE_USER -> newBucket(props.messageUserCapacity(), props.messageUserWindow());
        };
    }

    private static Bucket newBucket(int capacity, Duration window) {
        Bandwidth band = Bandwidth.builder()
                .capacity(capacity)
                .refillGreedy(capacity, window)
                .build();
        return Bucket.builder().addLimit(band).build();
    }

    public record Outcome(boolean permitted, long retryAfterSeconds) {
        public static Outcome allowed() { return new Outcome(true, 0L); }
        public static Outcome denied(long retry) { return new Outcome(false, retry); }
    }
}
