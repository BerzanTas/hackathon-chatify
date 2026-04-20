package com.chatify.common.ratelimit;

import com.chatify.auth.dto.LoginRequest;
import com.chatify.auth.dto.RegisterRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
@TestPropertySource(properties = {
        "app.rate-limit.enabled=true",
        "app.rate-limit.auth-ip-capacity=3",
        "app.rate-limit.auth-ip-window=PT1M"
})
class RateLimitIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @MockBean JavaMailSender mailSender;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RateLimiter limiter;

    @BeforeEach
    void resetBuckets() {
        limiter.reset(); // isolate cases — auth bucket is keyed by loopback IP
        Session session = Session.getInstance(new Properties());
        org.mockito.Mockito.when(mailSender.createMimeMessage())
                .thenAnswer(inv -> new MimeMessage(session));
    }

    @Test
    void loginBucketDeniesAfterCapacity() throws Exception {
        // Seed a legit user so we can issue valid login attempts without 401s
        // changing the signal.
        mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(
                                new RegisterRequest("rl1@ex.com", "rl1user", "supersecret123"))))
                .andReturn();
        // registration already consumed one token from the AUTH_IP bucket;
        // wipe so the login pass has a fresh budget of 3.
        limiter.reset();

        LoginRequest good = new LoginRequest("rl1@ex.com", "supersecret123");
        for (int i = 0; i < 3; i++) {
            MvcResult ok = mvc.perform(post("/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(good)))
                    .andReturn();
            assertThat(ok.getResponse().getStatus()).isEqualTo(200);
        }

        MvcResult denied = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(good)))
                .andReturn();
        assertThat(denied.getResponse().getStatus()).isEqualTo(429);
        assertThat(denied.getResponse().getHeader("Retry-After")).isNotBlank();
        assertThat(denied.getResponse().getContentAsString()).contains("RATE_LIMITED");
    }

    @Test
    void registerSharesAuthIpBucket() throws Exception {
        // Three registrations fill the bucket; the fourth must 429 even though
        // its payload is legitimate.
        for (int i = 0; i < 3; i++) {
            mvc.perform(post("/auth/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(
                            new RegisterRequest("rr" + i + "@ex.com", "rruser" + i, "supersecret123"))));
        }
        MvcResult denied = mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(
                                new RegisterRequest("rrX@ex.com", "rruserX", "supersecret123"))))
                .andReturn();
        assertThat(denied.getResponse().getStatus()).isEqualTo(429);
    }
}
