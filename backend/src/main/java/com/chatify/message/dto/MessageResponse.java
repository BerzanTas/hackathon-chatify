package com.chatify.message.dto;

import com.chatify.attachment.dto.AttachmentResponse;

import java.time.Instant;
import java.util.List;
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
        ReplyTo replyTo,
        List<AttachmentResponse> attachments
) {
    public record ReplyTo(
            UUID id,
            UUID senderId,
            String senderUsername,
            String snippet,
            boolean deleted
    ) {}
}
