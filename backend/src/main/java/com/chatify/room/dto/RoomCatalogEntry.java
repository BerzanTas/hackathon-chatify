package com.chatify.room.dto;

import java.util.UUID;

public record RoomCatalogEntry(
        UUID id,
        String name,
        String description,
        long memberCount
) {}
