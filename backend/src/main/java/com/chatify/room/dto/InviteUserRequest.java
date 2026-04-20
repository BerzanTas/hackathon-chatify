package com.chatify.room.dto;

import jakarta.validation.constraints.NotBlank;

public record InviteUserRequest(
        @NotBlank String username
) {}
