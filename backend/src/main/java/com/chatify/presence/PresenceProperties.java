package com.chatify.presence;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "app.presence")
public record PresenceProperties(
        Duration onlineThreshold,
        Duration tabTtl,
        Duration aggregatorInterval,
        Duration disconnectGrace
) {
    public PresenceProperties {
        if (onlineThreshold == null) onlineThreshold = Duration.ofSeconds(60);
        if (tabTtl == null) tabTtl = Duration.ofSeconds(90);
        if (aggregatorInterval == null) aggregatorInterval = Duration.ofSeconds(5);
        if (disconnectGrace == null) disconnectGrace = Duration.ofSeconds(3);
    }
}
