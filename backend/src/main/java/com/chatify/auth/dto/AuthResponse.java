package com.chatify.auth.dto;

import java.util.UUID;

public record AuthResponse(
        String accessToken,
        long expiresInSeconds,
        UserView user
) {
    public record UserView(UUID id, String email, String username) {}
}
