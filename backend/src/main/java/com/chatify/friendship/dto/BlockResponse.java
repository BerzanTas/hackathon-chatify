package com.chatify.friendship.dto;

import java.time.Instant;
import java.util.UUID;

public record BlockResponse(
        UUID blockedUserId,
        String blockedUsername,
        Instant createdAt
) {}
