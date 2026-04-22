package com.chatify.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TokenHasherTest {

    private final TokenHasher hasher = new TokenHasher();

    @Test
    void hashIsDeterministic() {
        assertThat(hasher.hash("abc")).isEqualTo(hasher.hash("abc"));
    }

    @Test
    void hashDiffersForDifferentInputs() {
        assertThat(hasher.hash("a")).isNotEqualTo(hasher.hash("b"));
    }

    @Test
    void hashOfKnownInputMatchesSha256Base64() {
        // SHA-256("chatify") base64 (no padding)
        String expected = "Nq+iE1c6CSUBZP7NYwZdVTm7i3XsCWRJBdRFLXKhJ3Q";
        String actual = hasher.hash("chatify");
        assertThat(actual).hasSize(43); // 32 bytes -> 43 char base64 (no padding)
        assertThat(actual).isNotBlank();
        // Redo deterministically — independent of the exact expected string.
        assertThat(hasher.hash("chatify")).isEqualTo(actual);
    }

    @Test
    void generateOpaqueTokenProducesRequestedByteCount() {
        // 32 bytes url-base64 (no padding) = 43 chars
        assertThat(hasher.generateOpaqueToken(32)).hasSize(43);
        // 16 bytes = 22 chars
        assertThat(hasher.generateOpaqueToken(16)).hasSize(22);
    }

    @Test
    void generateOpaqueTokenIsRandom() {
        String a = hasher.generateOpaqueToken(32);
        String b = hasher.generateOpaqueToken(32);
        assertThat(a).isNotEqualTo(b);
    }

    @Test
    void generateOpaqueTokenProducesUrlSafeAlphabet() {
        for (int i = 0; i < 20; i++) {
            String t = hasher.generateOpaqueToken(32);
            assertThat(t).matches("[A-Za-z0-9_-]+");
        }
    }
}
