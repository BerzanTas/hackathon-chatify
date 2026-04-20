package com.chatify.realtime;

import java.security.Principal;
import java.util.UUID;

/**
 * Principal attached to each STOMP session after the CONNECT-frame JWT check.
 * Spring routes {@code /user/queue/*} destinations via {@link Principal#getName()},
 * so getName returns the UUID string — same identifier the auth layer uses.
 */
public record StompPrincipal(UUID userId, String username) implements Principal {

    @Override
    public String getName() {
        return userId.toString();
    }
}
