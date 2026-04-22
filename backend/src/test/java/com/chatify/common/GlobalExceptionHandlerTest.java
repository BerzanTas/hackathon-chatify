package com.chatify.common;

import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void handlesAppExceptionWithItsStatusAndCode() {
        ResponseEntity<ErrorResponse> resp = handler.handleApp(AppException.conflict("E", "taken"));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().code()).isEqualTo("E");
        assertThat(resp.getBody().message()).isEqualTo("taken");
        assertThat(resp.getBody().status()).isEqualTo(409);
    }

    @Test
    void handlesValidationErrorsAsBadRequestWithFieldList() {
        BeanPropertyBindingResult br = new BeanPropertyBindingResult(new Object(), "body");
        br.addError(new FieldError("body", "email", "must not be blank"));
        br.addError(new FieldError("body", "username", "must be 3..32 chars"));
        MethodArgumentNotValidException ex = mock(MethodArgumentNotValidException.class);
        when(ex.getBindingResult()).thenReturn(br);

        ResponseEntity<ErrorResponse> resp = handler.handleValidation(ex);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().code()).isEqualTo("VALIDATION_FAILED");
        assertThat(resp.getBody().errors())
                .extracting(ErrorResponse.FieldError::field)
                .containsExactlyInAnyOrder("email", "username");
    }

    @Test
    void handlesConstraintViolationAsBadRequest() {
        ResponseEntity<ErrorResponse> resp = handler.handleConstraint(
                new ConstraintViolationException("bad params", java.util.Set.of()));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void handlesAuthenticationAs401() {
        ResponseEntity<ErrorResponse> resp = handler.handleAuth(new AuthenticationException("no") {});
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().code()).isEqualTo("UNAUTHORIZED");
    }

    @Test
    void handlesAccessDeniedAs403() {
        ResponseEntity<ErrorResponse> resp = handler.handleDenied(new AccessDeniedException("nope"));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().code()).isEqualTo("FORBIDDEN");
    }

    @Test
    void handlesUnexpectedAs500() {
        ResponseEntity<ErrorResponse> resp = handler.handleUnexpected(new RuntimeException("boom"));
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().code()).isEqualTo("INTERNAL_ERROR");
    }
}
