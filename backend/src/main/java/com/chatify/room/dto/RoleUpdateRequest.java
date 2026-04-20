package com.chatify.room.dto;

import com.chatify.conversation.ParticipantRole;
import jakarta.validation.constraints.NotNull;

public record RoleUpdateRequest(
        @NotNull ParticipantRole role
) {}
