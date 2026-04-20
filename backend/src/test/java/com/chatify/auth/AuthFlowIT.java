package com.chatify.auth;

import com.chatify.auth.dto.AuthResponse;
import com.chatify.auth.dto.LoginRequest;
import com.chatify.auth.dto.PasswordChangeRequest;
import com.chatify.auth.dto.PasswordResetConfirmRequest;
import com.chatify.auth.dto.PasswordResetRequestDto;
import com.chatify.auth.dto.RegisterRequest;
import com.chatify.auth.dto.SessionResponse;
import com.chatify.email.EmailEvent;
import com.chatify.email.EmailPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class AuthFlowIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @MockBean JavaMailSender mailSender;
    @SpyBean EmailPublisher emailPublisher;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void endToEndAuthFlow() throws Exception {
        stubMailSender();

        // register
        RegisterRequest register = new RegisterRequest("alice@example.com", "alice", "supersecret123");
        MvcResult registered = mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(register)))
                .andExpect(status().isOk())
                .andReturn();
        AuthResponse reg = json.readValue(registered.getResponse().getContentAsString(), AuthResponse.class);
        assertThat(reg.accessToken()).isNotBlank();
        assertThat(reg.user().username()).isEqualTo("alice");
        String firstCookie = cookieValue(registered, "chatify_refresh");
        assertThat(firstCookie).isNotBlank();

        // duplicate email/username both 409
        mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(register)))
                .andExpect(status().isConflict());

        // login
        MvcResult logged = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new LoginRequest("alice@example.com", "supersecret123"))))
                .andExpect(status().isOk())
                .andReturn();
        String loginCookie = cookieValue(logged, "chatify_refresh");

        // wrong password 401
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new LoginRequest("alice", "wrong"))))
                .andExpect(status().isUnauthorized());

        // refresh rotates cookie
        MvcResult refreshed = mvc.perform(post("/auth/refresh")
                        .cookie(new Cookie("chatify_refresh", loginCookie)))
                .andExpect(status().isOk())
                .andReturn();
        String rotatedCookie = cookieValue(refreshed, "chatify_refresh");
        assertThat(rotatedCookie).isNotEqualTo(loginCookie);

        // old refresh cookie no longer works
        mvc.perform(post("/auth/refresh")
                        .cookie(new Cookie("chatify_refresh", loginCookie)))
                .andExpect(status().isUnauthorized());

        // sessions list needs JWT
        mvc.perform(get("/auth/sessions")).andExpect(status().isUnauthorized());

        AuthResponse afterRefresh = json.readValue(refreshed.getResponse().getContentAsString(), AuthResponse.class);
        MvcResult sessionsResult = mvc.perform(get("/auth/sessions")
                        .header("Authorization", "Bearer " + afterRefresh.accessToken())
                        .cookie(new Cookie("chatify_refresh", rotatedCookie)))
                .andExpect(status().isOk())
                .andReturn();
        List<SessionResponse> sessions = json.readValue(
                sessionsResult.getResponse().getContentAsString(),
                json.getTypeFactory().constructCollectionType(List.class, SessionResponse.class));
        assertThat(sessions).hasSize(2);
        assertThat(sessions).filteredOn(SessionResponse::current).hasSize(1);

        // password change
        mvc.perform(post("/auth/password/change")
                        .header("Authorization", "Bearer " + afterRefresh.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new PasswordChangeRequest("supersecret123", "newpassword1234"))))
                .andExpect(status().isNoContent());

        // old password no longer works
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new LoginRequest("alice", "supersecret123"))))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new LoginRequest("alice", "newpassword1234"))))
                .andExpect(status().isOk());

        // revoke current session — subsequent refresh with its cookie fails
        SessionResponse current = sessions.stream().filter(SessionResponse::current).findFirst().orElseThrow();
        mvc.perform(delete("/auth/sessions/" + current.id())
                        .header("Authorization", "Bearer " + afterRefresh.accessToken()))
                .andExpect(status().isNoContent());
        mvc.perform(post("/auth/refresh")
                        .cookie(new Cookie("chatify_refresh", rotatedCookie)))
                .andExpect(status().isUnauthorized());

        // logout with any still-valid cookie is 204
        mvc.perform(post("/auth/logout"))
                .andExpect(status().isNoContent());
    }

    @Test
    void passwordResetFlowEnqueuesEmailAndResetsPassword() throws Exception {
        stubMailSender();

        mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new RegisterRequest("bob@example.com", "bob", "initialpass99"))))
                .andExpect(status().isOk());

        // request reset — always 204
        mvc.perform(post("/auth/password/reset-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new PasswordResetRequestDto("bob@example.com"))))
                .andExpect(status().isNoContent());

        // unknown email also 204 (no user enumeration)
        mvc.perform(post("/auth/password/reset-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new PasswordResetRequestDto("nobody@example.com"))))
                .andExpect(status().isNoContent());

        // capture the published EmailEvent to extract the raw token (only the hash is in DB)
        ArgumentCaptor<EmailEvent> captor = ArgumentCaptor.forClass(EmailEvent.class);
        verify(emailPublisher).publish(captor.capture());
        EmailEvent event = captor.getValue();
        assertThat(event.to()).isEqualTo("bob@example.com");
        assertThat(event.template()).isEqualTo("password-reset");
        String rawToken = event.variables().get("link").replaceFirst(".*token=", "");
        assertThat(rawToken).isNotBlank();

        // consumer eventually calls JavaMailSender.send
        verify(mailSender, timeout(5000)).send(any(MimeMessage.class));

        // confirm reset
        mvc.perform(post("/auth/password/reset-confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new PasswordResetConfirmRequest(rawToken, "brandnewpass!"))))
                .andExpect(status().isNoContent());

        // token cannot be reused
        mvc.perform(post("/auth/password/reset-confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new PasswordResetConfirmRequest(rawToken, "anotherone12"))))
                .andExpect(status().isBadRequest());

        // old password gone, new one works
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new LoginRequest("bob", "initialpass99"))))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new LoginRequest("bob", "brandnewpass!"))))
                .andExpect(status().isOk());
    }

    private void stubMailSender() {
        Session session = Session.getInstance(new Properties());
        org.mockito.Mockito.when(mailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage(session));
    }

    private static String cookieValue(MvcResult result, String name) {
        Cookie c = result.getResponse().getCookie(name);
        return c == null ? null : c.getValue();
    }
}
