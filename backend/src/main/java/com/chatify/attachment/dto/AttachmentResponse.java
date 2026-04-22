package com.chatify.attachment.dto;

import java.time.Instant;
import java.util.UUID;

public record AttachmentResponse(
        UUID id,
        String originalFilename,
        String mimeType,
        long sizeBytes,
        boolean image,
        String comment,
        Instant uploadedAt,
        String downloadUrl
) {}
