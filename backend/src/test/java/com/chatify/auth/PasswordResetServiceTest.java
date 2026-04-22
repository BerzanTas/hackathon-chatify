package com.chatify.auth;

import com.chatify.auth.dto.PasswordResetConfirmRequest;
import com.chatify.auth.dto.PasswordResetRequestDto;
import com.chatify.auth.entity.PasswordResetToken;
import com.chatify.auth.repository.PasswordResetTokenRepository;
import com.chatify.auth.repository.UserSessionRepository;
import com.chatify.common.AppException;
import com.chatify.common.TokenHasher;
import com.chatify.email.EmailEvent;
import com.chatify.email.EmailPublisher;
import com.chatify.user.User;
import com.chatify.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PasswordResetServiceTest {

    @Mock UserRepository userRepository;
    @Mock PasswordResetTokenRepository tokenRepository;
    @Mock UserSessionRepository sessionRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock TokenHasher tokenHasher;
    @Mock EmailPublisher emailPublisher;

    private PasswordResetService service;

    @BeforeEach
    void setUp() {
        service = new PasswordResetService(
                userRepository, tokenRepository, sessionRepository,
                passwordEncoder, tokenHasher, emailPublisher,
                Duration.ofHours(1),
                "https://chatify.local",
                "/reset-password");
    }

    private User user(UUID id, String email, String username, Instant deletedAt) {
        return User.builder()
                .id(id)
                .email(email)
                .username(username)
                .passwordHash("HASH")
                .deletedAt(deletedAt)
                .build();
    }

    // -------- requestReset --------

    @Test
    void requestResetForKnownUserPublishesEmailWithToken() {
        UUID uid = UUID.randomUUID();
        User u = user(uid, "alice@example.com", "Alice", null);
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(u));
        when(tokenHasher.generateOpaqueToken(anyInt())).thenReturn("RAW");
        when(tokenHasher.hash("RAW")).thenReturn("HASH-RAW");

        service.requestReset(new PasswordResetRequestDto("  Alice@Example.COM  "));

        ArgumentCaptor<PasswordResetToken> tokCap = ArgumentCaptor.forClass(PasswordResetToken.class);
        verify(tokenRepository).save(tokCap.capture());
        assertThat(tokCap.getValue().getUserId()).isEqualTo(uid);
        assertThat(tokCap.getValue().getTokenHash()).isEqualTo("HASH-RAW");
        assertThat(tokCap.getValue().getExpiresAt()).isAfter(Instant.now());

        ArgumentCaptor<EmailEvent> emailCap = ArgumentCaptor.forClass(EmailEvent.class);
        verify(emailPublisher).publish(emailCap.capture());
        EmailEvent sent = emailCap.getValue();
        assertThat(sent.to()).isEqualTo("alice@example.com");
        assertThat(sent.template()).isEqualTo("password-reset");
        assertThat(sent.variables().get("link")).isEqualTo("https://chatify.local/reset-password?token=RAW");
        assertThat(sent.variables().get("username")).isEqualTo("Alice");
    }

    @Test
    void requestResetUnknownEmailIsSilent() {
        when(userRepository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        service.requestReset(new PasswordResetRequestDto("ghost@example.com"));

        verifyNoInteractions(tokenRepository, emailPublisher);
    }

    @Test
    void requestResetSoftDeletedUserIsSilent() {
        User u = user(UUID.randomUUID(), "a@b.com", "Alice", Instant.now());
        when(userRepository.findByEmail("a@b.com")).thenReturn(Optional.of(u));

        service.requestReset(new PasswordResetRequestDto("a@b.com"));

        verifyNoInteractions(tokenRepository, emailPublisher);
    }

    // -------- confirmReset --------

    @Test
    void confirmResetInvalidTokenThrows() {
        when(tokenHasher.hash("bad")).thenReturn("H");
        when(tokenRepository.findByTokenHash("H")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.confirmReset(
                new PasswordResetConfirmRequest("bad", "password1")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("INVALID_TOKEN"));
    }

    @Test
    void confirmResetUsedTokenThrows() {
        PasswordResetToken used = PasswordResetToken.builder()
                .userId(UUID.randomUUID())
                .tokenHash("H")
                .expiresAt(Instant.now().plusSeconds(60))
                .usedAt(Instant.now().minusSeconds(1))
                .build();
        when(tokenHasher.hash("t")).thenReturn("H");
        when(tokenRepository.findByTokenHash("H")).thenReturn(Optional.of(used));

        assertThatThrownBy(() -> service.confirmReset(
                new PasswordResetConfirmRequest("t", "password1")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("USED_TOKEN"));
    }

    @Test
    void confirmResetExpiredTokenThrows() {
        PasswordResetToken exp = PasswordResetToken.builder()
                .userId(UUID.randomUUID())
                .tokenHash("H")
                .expiresAt(Instant.now().minusSeconds(1))
                .build();
        when(tokenHasher.hash("t")).thenReturn("H");
        when(tokenRepository.findByTokenHash("H")).thenReturn(Optional.of(exp));

        assertThatThrownBy(() -> service.confirmReset(
                new PasswordResetConfirmRequest("t", "password1")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("EXPIRED_TOKEN"));
    }

    @Test
    void confirmResetWithMissingUserThrowsInvalidToken() {
        UUID uid = UUID.randomUUID();
        PasswordResetToken ok = PasswordResetToken.builder()
                .userId(uid)
                .tokenHash("H")
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        when(tokenHasher.hash("t")).thenReturn("H");
        when(tokenRepository.findByTokenHash("H")).thenReturn(Optional.of(ok));
        when(userRepository.findById(uid)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.confirmReset(
                new PasswordResetConfirmRequest("t", "password1")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("INVALID_TOKEN"));
    }

    @Test
    void confirmResetSuccessUpdatesPasswordMarksUsedAndNukesSessions() {
        UUID uid = UUID.randomUUID();
        PasswordResetToken ok = PasswordResetToken.builder()
                .userId(uid)
                .tokenHash("H")
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        User u = user(uid, "a@b.com", "Alice", null);
        when(tokenHasher.hash("t")).thenReturn("H");
        when(tokenRepository.findByTokenHash("H")).thenReturn(Optional.of(ok));
        when(userRepository.findById(uid)).thenReturn(Optional.of(u));
        when(passwordEncoder.encode("newpassword1")).thenReturn("NEW-HASH");

        service.confirmReset(new PasswordResetConfirmRequest("t", "newpassword1"));

        assertThat(u.getPasswordHash()).isEqualTo("NEW-HASH");
        assertThat(ok.getUsedAt()).isNotNull();
        verify(userRepository).save(u);
        verify(tokenRepository).save(ok);
        verify(sessionRepository).deleteAllByUserId(uid);
    }
}
