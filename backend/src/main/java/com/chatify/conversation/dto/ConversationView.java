package com.chatify.conversation.dto;

import com.chatify.conversation.ConversationType;
import com.chatify.conversation.ParticipantRole;
import com.chatify.room.RoomVisibility;

import java.time.Instant;
import java.util.UUID;

public record ConversationView(
        UUID id,
        ConversationType type,
        Instant createdAt,
        long memberCount,
        long unreadCount,
        ParticipantRole myRole,
        RoomDetails room,
        DmDetails dm
) {
    public record RoomDetails(String name, String description, RoomVisibility visibility, Instant updatedAt) {}

    public record DmDetails(UUID otherUserId, String otherUsername) {}
}
