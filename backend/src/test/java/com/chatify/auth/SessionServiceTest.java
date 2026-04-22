package com.chatify.auth;

import com.chatify.auth.dto.SessionResponse;
import com.chatify.auth.entity.UserSession;
import com.chatify.auth.repository.UserSessionRepository;
import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.common.TokenHasher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SessionServiceTest {

    @Mock UserSessionRepository sessionRepository;
    @Mock TokenHasher tokenHasher;

    @InjectMocks SessionService service;

    private AppUserPrincipal me;

    @BeforeEach
    void setUp() {
        me = new AppUserPrincipal(UUID.randomUUID(), "alice");
    }

    private UserSession session(UUID id, UUID userId, String hash) {
        return UserSession.builder()
                .id(id)
                .userId(userId)
                .refreshTokenHash(hash)
                .userAgent("UA")
                .ip("1.2.3.4")
                .createdAt(Instant.now().minusSeconds(60))
                .lastSeenAt(Instant.now().minusSeconds(30))
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
    }

    @Test
    void listSessionsMarksCurrentByHashMatch() {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UserSession current = session(s1, me.id(), "HASH-CURRENT");
        UserSession other = session(s2, me.id(), "HASH-OTHER");
        when(tokenHasher.hash("raw")).thenReturn("HASH-CURRENT");
        when(sessionRepository.findAllByUserIdAndExpiresAtAfterOrderByLastSeenAtDesc(eq(me.id()), any()))
                .thenReturn(List.of(current, other));

        List<SessionResponse> out = service.listSessions(me, "raw");

        assertThat(out).hasSize(2);
        assertThat(out).filteredOn(SessionResponse::current).hasSize(1);
        assertThat(out.stream().filter(SessionResponse::current).findFirst().orElseThrow().id()).isEqualTo(s1);
    }

    @Test
    void listSessionsHandlesNullRefreshToken() {
        UUID s1 = UUID.randomUUID();
        when(sessionRepository.findAllByUserIdAndExpiresAtAfterOrderByLastSeenAtDesc(eq(me.id()), any()))
                .thenReturn(List.of(session(s1, me.id(), "HASH")));

        List<SessionResponse> out = service.listSessions(me, null);

        assertThat(out).hasSize(1);
        assertThat(out.get(0).current()).isFalse();
    }

    @Test
    void revokeSessionDeletesWhenOwnedByMe() {
        UUID sid = UUID.randomUUID();
        UserSession s = session(sid, me.id(), "H");
        when(sessionRepository.findById(sid)).thenReturn(Optional.of(s));

        service.revokeSession(me, sid);

        verify(sessionRepository).delete(s);
    }

    @Test
    void revokeSessionRejectsOtherUsers() {
        UUID sid = UUID.randomUUID();
        UserSession s = session(sid, UUID.randomUUID(), "H"); // different owner
        when(sessionRepository.findById(sid)).thenReturn(Optional.of(s));

        assertThatThrownBy(() -> service.revokeSession(me, sid))
                .isInstanceOf(AppException.class)
                .hasMessageContaining("Cannot revoke another user's session");
    }

    @Test
    void revokeSessionNotFoundThrows404() {
        UUID sid = UUID.randomUUID();
        when(sessionRepository.findById(sid)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.revokeSession(me, sid))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("SESSION_NOT_FOUND"));
    }
}
