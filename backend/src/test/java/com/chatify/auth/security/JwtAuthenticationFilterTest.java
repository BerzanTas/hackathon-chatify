package com.chatify.auth.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class JwtAuthenticationFilterTest {

    private static final String SECRET_32 = "0123456789abcdef0123456789abcdef";

    private JwtService jwt;
    private JwtAuthenticationFilter filter;

    @BeforeEach
    void setUp() {
        jwt = new JwtService(SECRET_32, Duration.ofMinutes(15));
        filter = new JwtAuthenticationFilter(jwt);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void validBearerTokenPopulatesAppUserPrincipal() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwt.issue(userId, "alice");

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/whatever");
        req.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(req, resp, chain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isInstanceOf(AppUserPrincipal.class);
        AppUserPrincipal principal = (AppUserPrincipal) auth.getPrincipal();
        assertThat(principal.id()).isEqualTo(userId);
        assertThat(principal.username()).isEqualTo("alice");
    }

    @Test
    void malformedTokenClearsContext() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/whatever");
        req.addHeader("Authorization", "Bearer not-a-real-token");
        filter.doFilter(req, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void noAuthHeaderLeavesContextEmpty() throws Exception {
        filter.doFilter(new MockHttpServletRequest("GET", "/x"),
                new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void accessTokenQueryParamWorksForAttachmentDownload() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = jwt.issue(userId, "alice");

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/attachments/abc");
        req.setParameter("access_token", token);
        filter.doFilter(req, new MockHttpServletResponse(), new MockFilterChain());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(((AppUserPrincipal) auth.getPrincipal()).id()).isEqualTo(userId);
    }

    @Test
    void accessTokenQueryParamIgnoredForNonGet() throws Exception {
        String token = jwt.issue(UUID.randomUUID(), "alice");
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/attachments/abc");
        req.setParameter("access_token", token);
        filter.doFilter(req, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void accessTokenQueryParamIgnoredForNonAttachmentPath() throws Exception {
        String token = jwt.issue(UUID.randomUUID(), "alice");
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/messages/xyz");
        req.setParameter("access_token", token);
        filter.doFilter(req, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void preAuthenticatedContextSkipsExtraction() throws Exception {
        TestingAuthenticationToken pre = new TestingAuthenticationToken("other", "c");
        pre.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(pre);

        UUID userId = UUID.randomUUID();
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/x");
        req.addHeader("Authorization", "Bearer " + jwt.issue(userId, "alice"));
        filter.doFilter(req, new MockHttpServletResponse(), new MockFilterChain());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isSameAs(pre); // unchanged
    }
}
