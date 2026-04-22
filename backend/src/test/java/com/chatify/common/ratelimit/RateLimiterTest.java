package com.chatify.common.ratelimit;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterTest {

    private RateLimiter newLimiter(RateLimitProperties props) {
        return new RateLimiter(props, new SimpleMeterRegistry());
    }

    private RateLimitProperties propsEnabled(int authCap, int resetCap, int msgCap) {
        return new RateLimitProperties(
                true,
                authCap, Duration.ofMinutes(1),
                resetCap, Duration.ofHours(1),
                msgCap, Duration.ofSeconds(10)
        );
    }

    @Test
    void disabledShortCircuitsAndAlwaysAllows() {
        RateLimitProperties props = new RateLimitProperties(
                false, 1, Duration.ofMinutes(1),
                1, Duration.ofHours(1),
                1, Duration.ofSeconds(10));
        RateLimiter rl = newLimiter(props);

        for (int i = 0; i < 10; i++) {
            RateLimiter.Outcome out = rl.tryAcquire(RateLimiter.Rule.AUTH_IP, "ip");
            assertThat(out.permitted()).isTrue();
            assertThat(out.retryAfterSeconds()).isZero();
        }
    }

    @Test
    void enabledDeniesPastCapacityAndIncrementsMetric() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        RateLimiter rl = new RateLimiter(propsEnabled(2, 10, 10), meters);

        assertThat(rl.tryAcquire(RateLimiter.Rule.AUTH_IP, "ip-a").permitted()).isTrue();
        assertThat(rl.tryAcquire(RateLimiter.Rule.AUTH_IP, "ip-a").permitted()).isTrue();
        RateLimiter.Outcome denied = rl.tryAcquire(RateLimiter.Rule.AUTH_IP, "ip-a");
        assertThat(denied.permitted()).isFalse();
        assertThat(denied.retryAfterSeconds()).isGreaterThanOrEqualTo(1L);

        double count = meters.get("chatify.ratelimit.denied").counter().count();
        assertThat(count).isEqualTo(1.0);
    }

    @Test
    void bucketsAreIsolatedPerSubject() {
        RateLimiter rl = newLimiter(propsEnabled(1, 10, 10));

        assertThat(rl.tryAcquire(RateLimiter.Rule.AUTH_IP, "a").permitted()).isTrue();
        // second call for same subject denies
        assertThat(rl.tryAcquire(RateLimiter.Rule.AUTH_IP, "a").permitted()).isFalse();
        // different subject still has a fresh bucket
        assertThat(rl.tryAcquire(RateLimiter.Rule.AUTH_IP, "b").permitted()).isTrue();
    }

    @Test
    void bucketsAreIsolatedPerRule() {
        RateLimiter rl = newLimiter(propsEnabled(1, 1, 1));

        assertThat(rl.tryAcquire(RateLimiter.Rule.AUTH_IP, "k").permitted()).isTrue();
        assertThat(rl.tryAcquire(RateLimiter.Rule.AUTH_IP, "k").permitted()).isFalse();
        // Different rule with same subject gets its own bucket.
        assertThat(rl.tryAcquire(RateLimiter.Rule.RESET_IP, "k").permitted()).isTrue();
        assertThat(rl.tryAcquire(RateLimiter.Rule.MESSAGE_USER, "k").permitted()).isTrue();
    }

    @Test
    void resetWipesBuckets() {
        RateLimiter rl = newLimiter(propsEnabled(1, 10, 10));

        assertThat(rl.tryAcquire(RateLimiter.Rule.AUTH_IP, "k").permitted()).isTrue();
        assertThat(rl.tryAcquire(RateLimiter.Rule.AUTH_IP, "k").permitted()).isFalse();

        rl.reset();

        // fresh bucket after reset
        assertThat(rl.tryAcquire(RateLimiter.Rule.AUTH_IP, "k").permitted()).isTrue();
    }
}
