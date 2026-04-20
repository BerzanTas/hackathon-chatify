package com.chatify.auth;

import com.chatify.auth.AuthService.AuthResult;
import com.chatify.auth.dto.AuthResponse;
import com.chatify.auth.dto.LoginRequest;
import com.chatify.auth.dto.PasswordChangeRequest;
import com.chatify.auth.dto.PasswordResetConfirmRequest;
import com.chatify.auth.dto.PasswordResetRequestDto;
import com.chatify.auth.dto.RegisterRequest;
import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;
    private final PasswordResetService passwordResetService;
    private final String refreshCookieName;
    private final boolean refreshCookieSecure;

    public AuthController(AuthService authService,
                          PasswordResetService passwordResetService,
                          @Value("${app.refresh-token.cookie-name:chatify_refresh}") String refreshCookieName,
                          @Value("${app.refresh-token.cookie-secure:false}") boolean refreshCookieSecure) {
        this.authService = authService;
        this.passwordResetService = passwordResetService;
        this.refreshCookieName = refreshCookieName;
        this.refreshCookieSecure = refreshCookieSecure;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest req,
                                                 HttpServletRequest http,
                                                 HttpServletResponse response) {
        AuthResult result = authService.register(req, http.getHeader(HttpHeaders.USER_AGENT), clientIp(http));
        setRefreshCookie(response, result);
        return ResponseEntity.ok(result.response());
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest req,
                                              HttpServletRequest http,
                                              HttpServletResponse response) {
        AuthResult result = authService.login(req, http.getHeader(HttpHeaders.USER_AGENT), clientIp(http));
        setRefreshCookie(response, result);
        return ResponseEntity.ok(result.response());
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(HttpServletRequest http, HttpServletResponse response) {
        String rawToken = readRefreshCookie(http);
        AuthResult result = authService.refresh(rawToken, http.getHeader(HttpHeaders.USER_AGENT), clientIp(http));
        setRefreshCookie(response, result);
        return ResponseEntity.ok(result.response());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest http, HttpServletResponse response) {
        String rawToken = readRefreshCookie(http);
        authService.logout(rawToken);
        clearRefreshCookie(response);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password/change")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody PasswordChangeRequest req,
                                               @AuthenticationPrincipal AppUserPrincipal principal) {
        if (principal == null) {
            throw AppException.unauthorized("UNAUTHORIZED", "Authentication required");
        }
        authService.changePassword(principal, req);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password/reset-request")
    public ResponseEntity<Void> resetRequest(@Valid @RequestBody PasswordResetRequestDto req) {
        passwordResetService.requestReset(req);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password/reset-confirm")
    public ResponseEntity<Void> resetConfirm(@Valid @RequestBody PasswordResetConfirmRequest req) {
        passwordResetService.confirmReset(req);
        return ResponseEntity.noContent().build();
    }

    private void setRefreshCookie(HttpServletResponse response, AuthResult result) {
        ResponseCookie cookie = ResponseCookie.from(refreshCookieName, result.refreshToken())
                .httpOnly(true)
                .secure(refreshCookieSecure)
                .sameSite("Lax")
                .path("/auth")
                .maxAge(result.refreshTtl())
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearRefreshCookie(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(refreshCookieName, "")
                .httpOnly(true)
                .secure(refreshCookieSecure)
                .sameSite("Lax")
                .path("/auth")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private String readRefreshCookie(HttpServletRequest http) {
        Cookie[] cookies = http.getCookies();
        if (cookies == null) return null;
        for (Cookie c : cookies) {
            if (refreshCookieName.equals(c.getName())) return c.getValue();
        }
        return null;
    }

    private String clientIp(HttpServletRequest http) {
        String forwarded = http.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return comma > 0 ? forwarded.substring(0, comma).trim() : forwarded.trim();
        }
        return http.getRemoteAddr();
    }
}
