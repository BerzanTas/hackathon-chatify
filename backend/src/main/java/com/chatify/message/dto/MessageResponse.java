package com.chatify.message.dto;

import java.time.Instant;
import java.util.UUID;

public record MessageResponse(
        UUID id,
        UUID conversationId,
        UUID senderId,
        String senderUsername,
        String content,
        boolean edited,
        boolean deleted,
        Instant createdAt,
        Instant editedAt,
        ReplyTo replyTo
) {
    public record ReplyTo(
            UUID id,
            UUID senderId,
            String senderUsername,
            String snippet,
            boolean deleted
    ) {}
}
