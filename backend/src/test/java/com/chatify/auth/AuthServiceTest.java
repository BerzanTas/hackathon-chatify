package com.chatify.auth;

import com.chatify.auth.dto.LoginRequest;
import com.chatify.auth.dto.PasswordChangeRequest;
import com.chatify.auth.dto.RegisterRequest;
import com.chatify.auth.entity.UserSession;
import com.chatify.auth.repository.UserSessionRepository;
import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.auth.security.JwtService;
import com.chatify.common.AppException;
import com.chatify.common.TokenHasher;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock UserRepository userRepository;
    @Mock UserSessionRepository sessionRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock JwtService jwtService;
    @Mock TokenHasher tokenHasher;

    private AuthService service;

    @BeforeEach
    void setUp() {
        service = new AuthService(
                userRepository, sessionRepository, passwordEncoder,
                jwtService, tokenHasher, Duration.ofDays(30));
    }

    private User user(UUID id, String email, String username) {
        return User.builder()
                .id(id)
                .email(email)
                .username(username)
                .passwordHash("HASH")
                .build();
    }

    // -------- register --------

    @Test
    void registerTrimsAndLowercasesEmailAndIssuesTokens() {
        when(userRepository.existsByEmail("alice@example.com")).thenReturn(false);
        when(userRepository.existsByUsername("Alice")).thenReturn(false);
        when(passwordEncoder.encode("pw12345678")).thenReturn("HASH");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(UUID.randomUUID());
            return u;
        });
        when(tokenHasher.generateOpaqueToken(anyInt())).thenReturn("RAW-REFRESH");
        when(tokenHasher.hash("RAW-REFRESH")).thenReturn("HASH-REFRESH");
        when(jwtService.issue(any(UUID.class), eq("Alice"))).thenReturn("JWT");
        when(jwtService.accessTokenTtlSeconds()).thenReturn(900L);

        AuthService.AuthResult result = service.register(
                new RegisterRequest("  Alice@Example.COM  ", "  Alice  ", "pw12345678"),
                "UA", "1.2.3.4");

        ArgumentCaptor<User> userCap = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCap.capture());
        assertThat(userCap.getValue().getEmail()).isEqualTo("alice@example.com");
        assertThat(userCap.getValue().getUsername()).isEqualTo("Alice");

        ArgumentCaptor<UserSession> sessionCap = ArgumentCaptor.forClass(UserSession.class);
        verify(sessionRepository).save(sessionCap.capture());
        assertThat(sessionCap.getValue().getRefreshTokenHash()).isEqualTo("HASH-REFRESH");
        assertThat(sessionCap.getValue().getUserAgent()).isEqualTo("UA");
        assertThat(sessionCap.getValue().getIp()).isEqualTo("1.2.3.4");

        assertThat(result.response().accessToken()).isEqualTo("JWT");
        assertThat(result.refreshToken()).isEqualTo("RAW-REFRESH");
        assertThat(result.refreshTtl()).isEqualTo(Duration.ofDays(30));
    }

    @Test
    void registerRejectsTakenEmail() {
        when(userRepository.existsByEmail("a@b.com")).thenReturn(true);
        assertThatThrownBy(() -> service.register(
                new RegisterRequest("a@b.com", "Bob", "password1"), "UA", "ip"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("EMAIL_TAKEN"));
    }

    @Test
    void registerRejectsTakenUsername() {
        when(userRepository.existsByEmail("a@b.com")).thenReturn(false);
        when(userRepository.existsByUsername("Bob")).thenReturn(true);
        assertThatThrownBy(() -> service.register(
                new RegisterRequest("a@b.com", "Bob", "password1"), "UA", "ip"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("USERNAME_TAKEN"));
    }

    // -------- login --------

    @Test
    void loginByEmailUsesFindByEmailLowerCase() {
        User u = user(UUID.randomUUID(), "alice@example.com", "Alice");
        when(userRepository.findByEmail("alice@example.com")).thenReturn(Optional.of(u));
        when(passwordEncoder.matches("pw", "HASH")).thenReturn(true);
        when(tokenHasher.generateOpaqueToken(anyInt())).thenReturn("RT");
        when(tokenHasher.hash(anyString())).thenReturn("HR");
        when(jwtService.issue(any(), any())).thenReturn("JWT");

        AuthService.AuthResult r = service.login(
                new LoginRequest("  Alice@Example.COM  ", "pw"), "UA", "ip");

        assertThat(r.response().accessToken()).isEqualTo("JWT");
        assertThat(r.refreshToken()).isEqualTo("RT");
    }

    @Test
    void loginByUsernameUsesFindByUsername() {
        User u = user(UUID.randomUUID(), "alice@example.com", "Alice");
        when(userRepository.findByUsername("Alice")).thenReturn(Optional.of(u));
        when(passwordEncoder.matches("pw", "HASH")).thenReturn(true);
        when(tokenHasher.generateOpaqueToken(anyInt())).thenReturn("RT");
        when(tokenHasher.hash(anyString())).thenReturn("HR");
        when(jwtService.issue(any(), any())).thenReturn("JWT");

        service.login(new LoginRequest("Alice", "pw"), "UA", "ip");

        verify(userRepository).findByUsername("Alice");
        verify(userRepository, never()).findByEmail(anyString());
    }

    @Test
    void loginUnknownUserThrowsInvalidCredentials() {
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.login(new LoginRequest("ghost", "pw"), "UA", "ip"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("INVALID_CREDENTIALS"));
    }

    @Test
    void loginSoftDeletedUserThrowsInvalidCredentials() {
        User u = user(UUID.randomUUID(), "a@b.com", "Alice");
        u.setDeletedAt(Instant.now());
        when(userRepository.findByUsername("Alice")).thenReturn(Optional.of(u));

        assertThatThrownBy(() -> service.login(new LoginRequest("Alice", "pw"), "UA", "ip"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("INVALID_CREDENTIALS"));
    }

    @Test
    void loginWrongPasswordThrowsInvalidCredentials() {
        User u = user(UUID.randomUUID(), "a@b.com", "Alice");
        when(userRepository.findByUsername("Alice")).thenReturn(Optional.of(u));
        when(passwordEncoder.matches("bad", "HASH")).thenReturn(false);

        assertThatThrownBy(() -> service.login(new LoginRequest("Alice", "bad"), "UA", "ip"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("INVALID_CREDENTIALS"));
    }

    // -------- refresh --------

    @Test
    void refreshMissingTokenThrows() {
        assertThatThrownBy(() -> service.refresh(null, "UA", "ip"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NO_REFRESH_TOKEN"));
        assertThatThrownBy(() -> service.refresh("  ", "UA", "ip"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NO_REFRESH_TOKEN"));
    }

    @Test
    void refreshUnknownTokenThrows() {
        when(tokenHasher.hash("raw")).thenReturn("H");
        when(sessionRepository.findByRefreshTokenHash("H")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("raw", "UA", "ip"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("INVALID_REFRESH_TOKEN"));
    }

    @Test
    void refreshExpiredSessionIsDeletedAndThrows() {
        UserSession expired = UserSession.builder()
                .id(UUID.randomUUID())
                .userId(UUID.randomUUID())
                .refreshTokenHash("H")
                .expiresAt(Instant.now().minusSeconds(10))
                .createdAt(Instant.now().minusSeconds(1000))
                .lastSeenAt(Instant.now().minusSeconds(100))
                .build();
        when(tokenHasher.hash("raw")).thenReturn("H");
        when(sessionRepository.findByRefreshTokenHash("H")).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> service.refresh("raw", "UA", "ip"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("EXPIRED_REFRESH_TOKEN"));
        verify(sessionRepository).delete(expired);
    }

    @Test
    void refreshWithValidSessionRotatesTokenAndReissuesJwt() {
        UUID uid = UUID.randomUUID();
        UserSession session = UserSession.builder()
                .id(UUID.randomUUID())
                .userId(uid)
                .refreshTokenHash("OLD-H")
                .createdAt(Instant.now().minusSeconds(1000))
                .lastSeenAt(Instant.now().minusSeconds(500))
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        User u = user(uid, "a@b.com", "Alice");
        when(tokenHasher.hash("raw-old")).thenReturn("OLD-H");
        when(sessionRepository.findByRefreshTokenHash("OLD-H")).thenReturn(Optional.of(session));
        when(userRepository.findById(uid)).thenReturn(Optional.of(u));
        when(tokenHasher.generateOpaqueToken(anyInt())).thenReturn("raw-new");
        when(tokenHasher.hash("raw-new")).thenReturn("NEW-H");
        when(jwtService.issue(uid, "Alice")).thenReturn("JWT2");
        when(jwtService.accessTokenTtlSeconds()).thenReturn(900L);

        AuthService.AuthResult r = service.refresh("raw-old", "UA2", "9.9.9.9");

        assertThat(r.refreshToken()).isEqualTo("raw-new");
        assertThat(session.getRefreshTokenHash()).isEqualTo("NEW-H");
        assertThat(session.getUserAgent()).isEqualTo("UA2");
        assertThat(session.getIp()).isEqualTo("9.9.9.9");
        verify(sessionRepository).save(session);
    }

    @Test
    void refreshValidSessionButMissingUserThrowsUserNotFound() {
        UUID uid = UUID.randomUUID();
        UserSession session = UserSession.builder()
                .id(UUID.randomUUID())
                .userId(uid)
                .refreshTokenHash("H")
                .createdAt(Instant.now())
                .lastSeenAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        when(tokenHasher.hash("raw")).thenReturn("H");
        when(sessionRepository.findByRefreshTokenHash("H")).thenReturn(Optional.of(session));
        when(userRepository.findById(uid)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("raw", "UA", "ip"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("USER_NOT_FOUND"));
    }

    // -------- logout --------

    @Test
    void logoutWithBlankOrNullIsNoop() {
        service.logout(null);
        service.logout("  ");
        verify(sessionRepository, never()).delete(any());
    }

    @Test
    void logoutDeletesSessionIfFound() {
        UserSession s = UserSession.builder().id(UUID.randomUUID()).refreshTokenHash("H").build();
        when(tokenHasher.hash("raw")).thenReturn("H");
        when(sessionRepository.findByRefreshTokenHash("H")).thenReturn(Optional.of(s));

        service.logout("raw");

        verify(sessionRepository).delete(s);
    }

    @Test
    void logoutUnknownHashDoesNothing() {
        when(tokenHasher.hash("raw")).thenReturn("H");
        when(sessionRepository.findByRefreshTokenHash("H")).thenReturn(Optional.empty());
        service.logout("raw");
        verify(sessionRepository, never()).delete(any());
    }

    // -------- changePassword --------

    @Test
    void changePasswordHappyPathUpdatesHash() {
        UUID uid = UUID.randomUUID();
        User u = user(uid, "a@b.com", "Alice");
        AppUserPrincipal me = new AppUserPrincipal(uid, "Alice");
        when(userRepository.findById(uid)).thenReturn(Optional.of(u));
        when(passwordEncoder.matches("current", "HASH")).thenReturn(true);
        when(passwordEncoder.encode("newpassword1")).thenReturn("NEW-HASH");

        service.changePassword(me, new PasswordChangeRequest("current", "newpassword1"));

        assertThat(u.getPasswordHash()).isEqualTo("NEW-HASH");
        verify(userRepository).save(u);
    }

    @Test
    void changePasswordMissingUserThrowsUnauthorized() {
        UUID uid = UUID.randomUUID();
        AppUserPrincipal me = new AppUserPrincipal(uid, "Alice");
        when(userRepository.findById(uid)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.changePassword(me,
                new PasswordChangeRequest("current", "newpassword1")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("USER_NOT_FOUND"));
    }

    @Test
    void changePasswordWrongCurrentThrowsBadRequest() {
        UUID uid = UUID.randomUUID();
        AppUserPrincipal me = new AppUserPrincipal(uid, "Alice");
        User u = user(uid, "a@b.com", "Alice");
        when(userRepository.findById(uid)).thenReturn(Optional.of(u));
        when(passwordEncoder.matches("wrong", "HASH")).thenReturn(false);

        assertThatThrownBy(() -> service.changePassword(me,
                new PasswordChangeRequest("wrong", "newpassword1")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("INVALID_PASSWORD"));
    }
}
