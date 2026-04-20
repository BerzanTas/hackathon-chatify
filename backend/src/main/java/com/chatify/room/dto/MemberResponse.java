package com.chatify.room.dto;

import com.chatify.conversation.ParticipantRole;

import java.time.Instant;
import java.util.UUID;

public record MemberResponse(
        UUID userId,
        String username,
        ParticipantRole role,
        Instant joinedAt
) {}
