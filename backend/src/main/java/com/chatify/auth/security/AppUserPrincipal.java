package com.chatify.auth.security;

import java.util.UUID;

public record AppUserPrincipal(UUID id, String username) {
}
