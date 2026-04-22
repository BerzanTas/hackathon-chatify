package com.chatify.common.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Token-bucket tuning for the rate limiter. Auth buckets are keyed by
 * client IP so anonymous traffic is throttled; message send is keyed by
 * user id so a chatty client doesn't saturate the broker.
 */
@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(
        boolean enabled,
        int authIpCapacity,
        Duration authIpWindow,
        int resetIpCapacity,
        Duration resetIpWindow,
        int messageUserCapacity,
        Duration messageUserWindow
) {
    public RateLimitProperties {
        if (authIpCapacity <= 0) authIpCapacity = 20;
        if (authIpWindow == null) authIpWindow = Duration.ofMinutes(1);
        if (resetIpCapacity <= 0) resetIpCapacity = 5;
        if (resetIpWindow == null) resetIpWindow = Duration.ofHours(1);
        if (messageUserCapacity <= 0) messageUserCapacity = 30;
        if (messageUserWindow == null) messageUserWindow = Duration.ofSeconds(10);
    }
}
