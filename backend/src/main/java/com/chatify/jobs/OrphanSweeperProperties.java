package com.chatify.jobs;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.orphan-sweeper")
public record OrphanSweeperProperties(boolean enabled, String cron) {
    public OrphanSweeperProperties {
        if (cron == null || cron.isBlank()) cron = "0 0 3 * * *";
    }
}
