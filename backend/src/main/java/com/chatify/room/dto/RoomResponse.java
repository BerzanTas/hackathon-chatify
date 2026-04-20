package com.chatify.room.dto;

import com.chatify.conversation.ParticipantRole;
import com.chatify.room.RoomVisibility;

import java.time.Instant;
import java.util.UUID;

public record RoomResponse(
        UUID id,
        String name,
        String description,
        RoomVisibility visibility,
        Instant createdAt,
        Instant updatedAt,
        long memberCount,
        ParticipantRole viewerRole
) {}
