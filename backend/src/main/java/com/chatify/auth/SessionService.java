package com.chatify.auth;

import com.chatify.auth.dto.SessionResponse;
import com.chatify.auth.entity.UserSession;
import com.chatify.auth.repository.UserSessionRepository;
import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.common.TokenHasher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class SessionService {

    private final UserSessionRepository sessionRepository;
    private final TokenHasher tokenHasher;

    public SessionService(UserSessionRepository sessionRepository, TokenHasher tokenHasher) {
        this.sessionRepository = sessionRepository;
        this.tokenHasher = tokenHasher;
    }

    @Transactional(readOnly = true)
    public List<SessionResponse> listSessions(AppUserPrincipal principal, String currentRefreshToken) {
        String currentHash = currentRefreshToken == null ? null : tokenHasher.hash(currentRefreshToken);
        return sessionRepository.findAllByUserIdAndExpiresAtAfterOrderByLastSeenAtDesc(principal.id(), Instant.now())
                .stream()
                .map(s -> toView(s, currentHash))
                .toList();
    }

    @Transactional
    public void revokeSession(AppUserPrincipal principal, UUID sessionId) {
        UserSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> AppException.notFound("SESSION_NOT_FOUND", "Session not found"));
        if (!session.getUserId().equals(principal.id())) {
            throw AppException.forbidden("SESSION_FORBIDDEN", "Cannot revoke another user's session");
        }
        sessionRepository.delete(session);
    }

    private SessionResponse toView(UserSession s, String currentHash) {
        boolean current = currentHash != null && currentHash.equals(s.getRefreshTokenHash());
        return new SessionResponse(
                s.getId(),
                s.getUserAgent(),
                s.getIp(),
                s.getCreatedAt(),
                s.getLastSeenAt(),
                s.getExpiresAt(),
                current
        );
    }
}
