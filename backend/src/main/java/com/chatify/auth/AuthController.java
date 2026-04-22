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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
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
    private final AuthCookies authCookies;

    public AuthController(AuthService authService,
                          PasswordResetService passwordResetService,
                          AuthCookies authCookies) {
        this.authService = authService;
        this.passwordResetService = passwordResetService;
        this.authCookies = authCookies;
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest req,
                                                 HttpServletRequest http,
                                                 HttpServletResponse response) {
        AuthResult result = authService.register(req, http.getHeader(HttpHeaders.USER_AGENT), clientIp(http));
        authCookies.setRefreshCookie(response, result.refreshToken(), result.refreshTtl());
        return ResponseEntity.ok(result.response());
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest req,
                                              HttpServletRequest http,
                                              HttpServletResponse response) {
        AuthResult result = authService.login(req, http.getHeader(HttpHeaders.USER_AGENT), clientIp(http));
        authCookies.setRefreshCookie(response, result.refreshToken(), result.refreshTtl());
        return ResponseEntity.ok(result.response());
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(HttpServletRequest http, HttpServletResponse response) {
        String rawToken = authCookies.readRefreshCookie(http);
        AuthResult result = authService.refresh(rawToken, http.getHeader(HttpHeaders.USER_AGENT), clientIp(http));
        authCookies.setRefreshCookie(response, result.refreshToken(), result.refreshTtl());
        return ResponseEntity.ok(result.response());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest http, HttpServletResponse response) {
        String rawToken = authCookies.readRefreshCookie(http);
        authService.logout(rawToken);
        authCookies.clearRefreshCookie(response);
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

    private String clientIp(HttpServletRequest http) {
        String forwarded = http.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return comma > 0 ? forwarded.substring(0, comma).trim() : forwarded.trim();
        }
        return http.getRemoteAddr();
    }
}
