package com.chatify.conversation.dto;

import com.chatify.conversation.ConversationType;
import com.chatify.conversation.ParticipantRole;

import java.time.Instant;
import java.util.UUID;

public record ConversationSummary(
        UUID id,
        ConversationType type,
        String displayName,
        UUID otherUserId,
        ParticipantRole myRole,
        long unreadCount,
        MessagePreview lastMessage
) {
    public record MessagePreview(
            UUID id,
            UUID senderId,
            String senderUsername,
            String snippet,
            Instant createdAt
    ) {}
}
