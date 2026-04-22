package com.chatify.common;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

class AppExceptionTest {

    @Test
    void badRequestCarries400AndCode() {
        AppException ex = AppException.badRequest("BAD", "bad thing");
        assertThat(ex.status()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(ex.code()).isEqualTo("BAD");
        assertThat(ex.getMessage()).isEqualTo("bad thing");
    }

    @Test
    void conflictCarries409() {
        assertThat(AppException.conflict("X", "y").status()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void unauthorizedCarries401() {
        assertThat(AppException.unauthorized("X", "y").status()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void forbiddenCarries403() {
        assertThat(AppException.forbidden("X", "y").status()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void notFoundCarries404() {
        assertThat(AppException.notFound("X", "y").status()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void customConstructorRetainsStatus() {
        AppException ex = new AppException(HttpStatus.INTERNAL_SERVER_ERROR, "BOOM", "broke");
        assertThat(ex.status()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(ex.code()).isEqualTo("BOOM");
        assertThat(ex.getMessage()).isEqualTo("broke");
    }
}
