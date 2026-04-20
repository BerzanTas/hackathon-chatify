package com.chatify.common.ratelimit;

import com.chatify.auth.security.AppUserPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Enforces rate limits on the endpoints the plan calls out: login, register,
 * password reset-request, and message send. Keyed by IP for anonymous traffic
 * and by user id when a principal is already on the {@link SecurityContext}
 * (JWT filter runs before this one).
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Pattern MESSAGE_POST = Pattern.compile("^/conversations/[^/]+/messages/?$");

    private final RateLimiter limiter;
    private final ObjectMapper json;

    public RateLimitFilter(RateLimiter limiter, ObjectMapper json) {
        this.limiter = limiter;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        RateLimiter.Rule rule = ruleFor(request);
        if (rule == null) {
            chain.doFilter(request, response);
            return;
        }
        String subject = subjectFor(rule, request);
        RateLimiter.Outcome outcome = limiter.tryAcquire(rule, subject);
        if (outcome.permitted()) {
            chain.doFilter(request, response);
            return;
        }
        respond429(response, outcome.retryAfterSeconds());
    }

    private RateLimiter.Rule ruleFor(HttpServletRequest request) {
        if (!HttpMethod.POST.matches(request.getMethod())) return null;
        String path = UriComponentsBuilder.fromUriString(request.getRequestURI()).build().getPath();
        if (path == null) return null;
        if ("/auth/login".equals(path) || "/auth/register".equals(path)) return RateLimiter.Rule.AUTH_IP;
        if ("/auth/password/reset-request".equals(path)) return RateLimiter.Rule.RESET_IP;
        if (MESSAGE_POST.matcher(path).matches()) return RateLimiter.Rule.MESSAGE_USER;
        return null;
    }

    private String subjectFor(RateLimiter.Rule rule, HttpServletRequest request) {
        if (rule == RateLimiter.Rule.MESSAGE_USER) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof AppUserPrincipal p) {
                return "user:" + p.id();
            }
            return "anon:" + clientIp(request);
        }
        return "ip:" + clientIp(request);
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int comma = forwarded.indexOf(',');
            return comma > 0 ? forwarded.substring(0, comma).trim() : forwarded.trim();
        }
        return request.getRemoteAddr();
    }

    private void respond429(HttpServletResponse response, long retrySeconds) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retrySeconds));
        Map<String, Object> body = Map.of(
                "status", 429,
                "code", "RATE_LIMITED",
                "message", "Too many requests. Retry after " + retrySeconds + "s.");
        response.getWriter().write(json.writeValueAsString(body));
        response.getWriter().flush();
    }
}
