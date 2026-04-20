package com.chatify.friendship.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record FriendRequestBody(
        @NotBlank String username,
        @Size(max = 280) String message
) {}
