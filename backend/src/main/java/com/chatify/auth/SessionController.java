package com.chatify.auth;

import com.chatify.auth.dto.SessionResponse;
import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/auth/sessions")
public class SessionController {

    private final SessionService sessionService;
    private final String refreshCookieName;

    public SessionController(SessionService sessionService,
                             @Value("${app.refresh-token.cookie-name:chatify_refresh}") String refreshCookieName) {
        this.sessionService = sessionService;
        this.refreshCookieName = refreshCookieName;
    }

    @GetMapping
    public ResponseEntity<List<SessionResponse>> list(@AuthenticationPrincipal AppUserPrincipal principal,
                                                      HttpServletRequest http) {
        requireAuth(principal);
        return ResponseEntity.ok(sessionService.listSessions(principal, readRefreshCookie(http)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> revoke(@PathVariable UUID id,
                                       @AuthenticationPrincipal AppUserPrincipal principal) {
        requireAuth(principal);
        sessionService.revokeSession(principal, id);
        return ResponseEntity.noContent().build();
    }

    private void requireAuth(AppUserPrincipal principal) {
        if (principal == null) {
            throw AppException.unauthorized("UNAUTHORIZED", "Authentication required");
        }
    }

    private String readRefreshCookie(HttpServletRequest http) {
        Cookie[] cookies = http.getCookies();
        if (cookies == null) return null;
        for (Cookie c : cookies) {
            if (refreshCookieName.equals(c.getName())) return c.getValue();
        }
        return null;
    }
}
