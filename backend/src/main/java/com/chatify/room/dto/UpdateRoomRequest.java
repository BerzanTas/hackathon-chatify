package com.chatify.room.dto;

import com.chatify.room.RoomVisibility;
import jakarta.validation.constraints.Size;

public record UpdateRoomRequest(
        @Size(max = 2000) String description,
        RoomVisibility visibility
) {}
