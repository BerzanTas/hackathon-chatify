package com.chatify.presence.dto;

import com.chatify.presence.PresenceState;

import java.time.Instant;
import java.util.UUID;

public record PresenceEvent(
        UUID userId,
        String username,
        PresenceState state,
        Instant at
) {}
