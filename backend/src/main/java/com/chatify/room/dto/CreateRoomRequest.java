package com.chatify.room.dto;

import com.chatify.room.RoomVisibility;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateRoomRequest(
        @NotBlank
        @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9._-]{2,31}$",
                message = "name must be 3–32 chars; letters, digits, . _ - only; cannot start with punctuation")
        String name,

        @Size(max = 2000) String description,

        @NotNull RoomVisibility visibility
) {}
