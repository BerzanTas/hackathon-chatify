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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

@Service
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);
    private static final int RESET_TOKEN_BYTES = 32;

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final UserSessionRepository sessionRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenHasher tokenHasher;
    private final EmailPublisher emailPublisher;
    private final Duration tokenTtl;
    private final String frontendBaseUrl;
    private final String resetPath;

    public PasswordResetService(UserRepository userRepository,
                                PasswordResetTokenRepository tokenRepository,
                                UserSessionRepository sessionRepository,
                                PasswordEncoder passwordEncoder,
                                TokenHasher tokenHasher,
                                EmailPublisher emailPublisher,
                                @Value("${app.password-reset.token-ttl:PT1H}") Duration tokenTtl,
                                @Value("${app.frontend.base-url}") String frontendBaseUrl,
                                @Value("${app.frontend.reset-path:/reset-password}") String resetPath) {
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.sessionRepository = sessionRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenHasher = tokenHasher;
        this.emailPublisher = emailPublisher;
        this.tokenTtl = tokenTtl;
        this.frontendBaseUrl = frontendBaseUrl;
        this.resetPath = resetPath;
    }

    @Transactional
    public void requestReset(PasswordResetRequestDto req) {
        String email = req.email().trim().toLowerCase();
        Optional<User> userOpt = userRepository.findByEmail(email);
        if (userOpt.isEmpty() || userOpt.get().getDeletedAt() != null) {
            log.debug("Password reset requested for unknown email (swallowed)");
            return;
        }
        User user = userOpt.get();
        String rawToken = tokenHasher.generateOpaqueToken(RESET_TOKEN_BYTES);
        PasswordResetToken token = PasswordResetToken.builder()
                .userId(user.getId())
                .tokenHash(tokenHasher.hash(rawToken))
                .expiresAt(Instant.now().plus(tokenTtl))
                .build();
        tokenRepository.save(token);

        String link = frontendBaseUrl + resetPath + "?token=" + rawToken;
        emailPublisher.publish(new EmailEvent(
                user.getEmail(),
                "Reset your Chatify password",
                "password-reset",
                Map.of(
                        "username", user.getUsername(),
                        "link", link,
                        "ttlMinutes", String.valueOf(tokenTtl.toMinutes())
                )
        ));
    }

    @Transactional
    public void confirmReset(PasswordResetConfirmRequest req) {
        String hash = tokenHasher.hash(req.token());
        PasswordResetToken token = tokenRepository.findByTokenHash(hash)
                .orElseThrow(() -> AppException.badRequest("INVALID_TOKEN", "Reset token invalid"));
        if (token.getUsedAt() != null) {
            throw AppException.badRequest("USED_TOKEN", "Reset token already used");
        }
        if (token.getExpiresAt().isBefore(Instant.now())) {
            throw AppException.badRequest("EXPIRED_TOKEN", "Reset token expired");
        }
        User user = userRepository.findById(token.getUserId())
                .orElseThrow(() -> AppException.badRequest("INVALID_TOKEN", "Reset token invalid"));
        user.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        userRepository.save(user);
        token.setUsedAt(Instant.now());
        tokenRepository.save(token);
        sessionRepository.deleteAllByUserId(user.getId());
    }
}
