package com.chatify.friendship.dto;

import com.chatify.friendship.FriendshipStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Direction field tells the caller which side they are on:
 *  - OUTGOING: I sent the request, addressee is the other user.
 *  - INCOMING: The other user sent me a request.
 *  - MUTUAL: We're friends (status ACCEPTED).
 */
public record FriendshipResponse(
        UUID otherUserId,
        String otherUsername,
        FriendshipStatus status,
        Direction direction,
        String requestMessage,
        Instant requestedAt,
        Instant respondedAt
) {
    public enum Direction { INCOMING, OUTGOING, MUTUAL }
}
