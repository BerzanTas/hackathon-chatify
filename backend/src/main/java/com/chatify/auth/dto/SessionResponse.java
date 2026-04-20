package com.chatify.auth.dto;

import java.time.Instant;
import java.util.UUID;

public record SessionResponse(
        UUID id,
        String userAgent,
        String ip,
        Instant createdAt,
        Instant lastSeenAt,
        Instant expiresAt,
        boolean current
) {}
