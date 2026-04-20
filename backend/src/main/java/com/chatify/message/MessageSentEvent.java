package com.chatify.message;

import java.util.UUID;

/**
 * Published after a message is persisted (send / edit / delete). Consumed by
 * WebSocket fan-out in M4 — keeping the interface stable so M3 can stay
 * REST-only while the broadcast layer slots in later.
 */
public record MessageSentEvent(UUID conversationId, UUID messageId, Kind kind) {

    public enum Kind {
        CREATED, EDITED, DELETED
    }
}
