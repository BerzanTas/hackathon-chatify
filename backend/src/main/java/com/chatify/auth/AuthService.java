package com.chatify.auth;

import com.chatify.auth.dto.AuthResponse;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int REFRESH_TOKEN_BYTES = 32;

    private final UserRepository userRepository;
    private final UserSessionRepository sessionRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TokenHasher tokenHasher;
    private final Duration refreshTokenTtl;

    public AuthService(UserRepository userRepository,
                       UserSessionRepository sessionRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService,
                       TokenHasher tokenHasher,
                       @Value("${app.refresh-token.ttl:P30D}") Duration refreshTokenTtl) {
        this.userRepository = userRepository;
        this.sessionRepository = sessionRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.tokenHasher = tokenHasher;
        this.refreshTokenTtl = refreshTokenTtl;
    }

    public record AuthResult(AuthResponse response, String refreshToken, Duration refreshTtl) {}

    @Transactional
    public AuthResult register(RegisterRequest req, String userAgent, String ip) {
        String email = req.email().trim().toLowerCase();
        String username = req.username().trim();
        if (userRepository.existsByEmail(email)) {
            throw AppException.conflict("EMAIL_TAKEN", "Email already registered");
        }
        if (userRepository.existsByUsername(username)) {
            throw AppException.conflict("USERNAME_TAKEN", "Username already taken");
        }
        User user = User.builder()
                .email(email)
                .username(username)
                .passwordHash(passwordEncoder.encode(req.password()))
                .build();
        user = userRepository.save(user);
        return issueTokensFor(user, userAgent, ip);
    }

    @Transactional
    public AuthResult login(LoginRequest req, String userAgent, String ip) {
        String id = req.identifier().trim();
        Optional<User> userOpt = id.contains("@")
                ? userRepository.findByEmail(id.toLowerCase())
                : userRepository.findByUsername(id);
        User user = userOpt.orElseThrow(() -> AppException.unauthorized("INVALID_CREDENTIALS", "Invalid credentials"));
        if (user.getDeletedAt() != null) {
            throw AppException.unauthorized("INVALID_CREDENTIALS", "Invalid credentials");
        }
        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            throw AppException.unauthorized("INVALID_CREDENTIALS", "Invalid credentials");
        }
        return issueTokensFor(user, userAgent, ip);
    }

    @Transactional
    public AuthResult refresh(String rawRefreshToken, String userAgent, String ip) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw AppException.unauthorized("NO_REFRESH_TOKEN", "Refresh token missing");
        }
        String hash = tokenHasher.hash(rawRefreshToken);
        UserSession session = sessionRepository.findByRefreshTokenHash(hash)
                .orElseThrow(() -> AppException.unauthorized("INVALID_REFRESH_TOKEN", "Refresh token invalid"));
        if (session.getExpiresAt().isBefore(Instant.now())) {
            sessionRepository.delete(session);
            throw AppException.unauthorized("EXPIRED_REFRESH_TOKEN", "Refresh token expired");
        }
        User user = userRepository.findById(session.getUserId())
                .orElseThrow(() -> AppException.unauthorized("USER_NOT_FOUND", "User no longer exists"));
        String newToken = tokenHasher.generateOpaqueToken(REFRESH_TOKEN_BYTES);
        Instant now = Instant.now();
        session.setRefreshTokenHash(tokenHasher.hash(newToken));
        session.setLastSeenAt(now);
        session.setExpiresAt(now.plus(refreshTokenTtl));
        session.setUserAgent(userAgent);
        session.setIp(ip);
        sessionRepository.save(session);
        String jwt = jwtService.issue(user.getId(), user.getUsername());
        return new AuthResult(
                new AuthResponse(jwt, jwtService.accessTokenTtlSeconds(), toView(user)),
                newToken,
                refreshTokenTtl
        );
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) return;
        String hash = tokenHasher.hash(rawRefreshToken);
        sessionRepository.findByRefreshTokenHash(hash).ifPresent(sessionRepository::delete);
    }

    @Transactional
    public void changePassword(AppUserPrincipal principal, PasswordChangeRequest req) {
        User user = userRepository.findById(principal.id())
                .orElseThrow(() -> AppException.unauthorized("USER_NOT_FOUND", "User no longer exists"));
        if (!passwordEncoder.matches(req.currentPassword(), user.getPasswordHash())) {
            throw AppException.badRequest("INVALID_PASSWORD", "Current password is incorrect");
        }
        user.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        userRepository.save(user);
    }

    private AuthResult issueTokensFor(User user, String userAgent, String ip) {
        String rawRefresh = tokenHasher.generateOpaqueToken(REFRESH_TOKEN_BYTES);
        Instant now = Instant.now();
        UserSession session = UserSession.builder()
                .userId(user.getId())
                .refreshTokenHash(tokenHasher.hash(rawRefresh))
                .userAgent(userAgent)
                .ip(ip)
                .createdAt(now)
                .lastSeenAt(now)
                .expiresAt(now.plus(refreshTokenTtl))
                .build();
        sessionRepository.save(session);
        String jwt = jwtService.issue(user.getId(), user.getUsername());
        return new AuthResult(
                new AuthResponse(jwt, jwtService.accessTokenTtlSeconds(), toView(user)),
                rawRefresh,
                refreshTokenTtl
        );
    }

    private AuthResponse.UserView toView(User user) {
        return new AuthResponse.UserView(user.getId(), user.getEmail(), user.getUsername());
    }
}
