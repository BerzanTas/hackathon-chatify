package com.chatify.room;

import java.util.List;

/**
 * Emitted inside the delete-room transaction; an AFTER_COMMIT listener
 * unlinks the captured files once the cascade is durable.
 */
public record RoomDeletedEvent(List<String> storedPaths) {}
