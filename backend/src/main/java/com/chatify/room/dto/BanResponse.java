package com.chatify.room.dto;

import java.time.Instant;
import java.util.UUID;

public record BanResponse(
        UUID userId,
        String username,
        UUID bannedBy,
        String bannedByUsername,
        Instant createdAt
) {}
