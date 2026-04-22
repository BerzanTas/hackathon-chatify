package com.chatify.auth.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String SECRET_32 = "0123456789abcdef0123456789abcdef"; // exactly 32 bytes

    @Test
    void issuedTokenParsesBackToSameSubjectAndUsername() {
        JwtService jwt = new JwtService(SECRET_32, Duration.ofMinutes(15));
        UUID userId = UUID.randomUUID();
        String token = jwt.issue(userId, "alice");

        Jws<Claims> parsed = jwt.parse(token);
        Claims claims = parsed.getPayload();

        assertThat(claims.getSubject()).isEqualTo(userId.toString());
        assertThat(claims.get("username", String.class)).isEqualTo("alice");
    }

    @Test
    void accessTokenTtlSecondsReflectsConfiguredDuration() {
        JwtService jwt = new JwtService(SECRET_32, Duration.ofSeconds(900));
        assertThat(jwt.accessTokenTtlSeconds()).isEqualTo(900L);
    }

    @Test
    void shortSecretThrowsOnConstruction() {
        assertThatThrownBy(() -> new JwtService("tooshort", Duration.ofMinutes(15)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void parseRejectsGarbageToken() {
        JwtService jwt = new JwtService(SECRET_32, Duration.ofMinutes(15));
        assertThatThrownBy(() -> jwt.parse("not-a-real-jwt"))
                .isInstanceOf(RuntimeException.class);
    }
}
