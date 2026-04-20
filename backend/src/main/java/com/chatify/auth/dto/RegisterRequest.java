package com.chatify.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Pattern(regexp = "^[a-zA-Z0-9][a-zA-Z0-9._-]{2,31}$",
                message = "username must be 3–32 chars; letters, digits, . _ - only; cannot start with punctuation")
        String username,
        @NotBlank @Size(min = 8, max = 128) String password
) {}
