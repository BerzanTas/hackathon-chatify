package com.chatify.room.dto;

import java.time.Instant;
import java.util.UUID;

public record InvitationResponse(
        UUID roomId,
        String roomName,
        UUID userId,
        String username,
        UUID invitedBy,
        String invitedByUsername,
        Instant createdAt
) {}
