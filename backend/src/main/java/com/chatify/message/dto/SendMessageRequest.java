package com.chatify.message.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.UUID;

public record SendMessageRequest(
        @NotBlank String content,
        UUID replyToId
) {}
