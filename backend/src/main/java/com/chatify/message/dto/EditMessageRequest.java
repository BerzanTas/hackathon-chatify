package com.chatify.message.dto;

import jakarta.validation.constraints.NotBlank;

public record EditMessageRequest(
        @NotBlank String content
) {}
