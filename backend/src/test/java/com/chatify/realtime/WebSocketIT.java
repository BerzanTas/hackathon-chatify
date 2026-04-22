package com.chatify.realtime;

import com.chatify.auth.dto.AuthResponse;
import com.chatify.auth.dto.RegisterRequest;
import com.chatify.message.MessageSentEvent;
import com.chatify.message.dto.EditMessageRequest;
import com.chatify.message.dto.MessageResponse;
import com.chatify.message.dto.SendMessageRequest;
import com.chatify.realtime.dto.WsMessageEnvelope;
import com.chatify.room.RoomVisibility;
import com.chatify.room.dto.CreateRoomRequest;
import com.chatify.room.dto.RoomResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandler;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.lang.reflect.Type;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class WebSocketIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @MockBean JavaMailSender mailSender;

    @LocalServerPort int port;
    @Autowired ObjectMapper json;

    @Test
    void broadcastsOnSendEditDelete() throws Exception {
        stubMail();
        RestTemplate http = patchCapableRestTemplate();
        String base = "http://localhost:" + port;

        String alice = registerAndToken(http, base, "wsAlice", "wsalice@w.l");
        String bob = registerAndToken(http, base, "wsBob", "wsbob@w.l");

        RoomResponse room = createRoom(http, base, alice, "wsroom" + suffix(), RoomVisibility.PUBLIC);
        joinRoom(http, base, bob, room.id());

        WebSocketStompClient client = buildClient();

        BlockingQueue<WsMessageEnvelope> inbox = new LinkedBlockingQueue<>();
        StompSession session = connect(client, port, bob);
        session.subscribe("/topic/conversation." + room.id(), frameHandler(inbox));

        // CREATE
        MessageResponse sent = sendMessage(http, base, alice, room.id(), "hello bob");
        WsMessageEnvelope created = inbox.poll(5, TimeUnit.SECONDS);
        assertThat(created).isNotNull();
        assertThat(created.kind()).isEqualTo(MessageSentEvent.Kind.CREATED);
        assertThat(created.message().id()).isEqualTo(sent.id());
        assertThat(created.message().content()).isEqualTo("hello bob");

        // EDIT
        editMessage(http, base, alice, sent.id(), "hello edited");
        WsMessageEnvelope edited = inbox.poll(5, TimeUnit.SECONDS);
        assertThat(edited).isNotNull();
        assertThat(edited.kind()).isEqualTo(MessageSentEvent.Kind.EDITED);
        assertThat(edited.message().content()).isEqualTo("hello edited");
        assertThat(edited.message().edited()).isTrue();

        // DELETE
        deleteMessage(http, base, alice, sent.id());
        WsMessageEnvelope deleted = inbox.poll(5, TimeUnit.SECONDS);
        assertThat(deleted).isNotNull();
        assertThat(deleted.kind()).isEqualTo(MessageSentEvent.Kind.DELETED);
        assertThat(deleted.message().deleted()).isTrue();
        assertThat(deleted.message().content()).isNull();

        session.disconnect();
    }

    @Test
    void nonMemberCannotSubscribe() throws Exception {
        stubMail();
        RestTemplate http = patchCapableRestTemplate();
        String base = "http://localhost:" + port;

        String alice = registerAndToken(http, base, "wsPriv1Alice", "wspriv1alice@w.l");
        String bob = registerAndToken(http, base, "wsPriv1Bob", "wspriv1bob@w.l");

        RoomResponse privateRoom = createRoom(http, base, alice, "wspriv" + suffix(), RoomVisibility.PRIVATE);

        WebSocketStompClient client = buildClient();
        StompSession session = connect(client, port, bob);

        // Bob is not a member — the server-side auth in the channel interceptor
        // will reject the subscription. The client sees this as a broker ERROR
        // frame; the StompSession remains usable but the subscription never
        // delivers messages. We assert that no message arrives via the topic.
        BlockingQueue<WsMessageEnvelope> inbox = new LinkedBlockingQueue<>();
        try {
            session.subscribe("/topic/conversation." + privateRoom.id(), frameHandler(inbox));
        } catch (Exception ignored) {
            // Some broker configurations throw; treat as denial.
        }
        // Alice sends a message — Bob must not receive it.
        sendMessage(http, base, alice, privateRoom.id(), "secret");
        WsMessageEnvelope leaked = inbox.poll(2, TimeUnit.SECONDS);
        assertThat(leaked).isNull();

        try { session.disconnect(); } catch (IllegalStateException already) { /* server closed us */ }
    }

    @Test
    void connectWithoutJwtFails() throws Exception {
        stubMail();
        WebSocketStompClient client = buildClient();
        StompHeaders headers = new StompHeaders(); // no Authorization
        assertThatThrownBy(() -> client
                .connectAsync("ws://localhost:" + port + "/ws",
                        new WebSocketHttpHeaders(), headers, new StompSessionHandlerAdapter() {})
                .get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class);
    }

    // -------- helpers --------

    private RestTemplate patchCapableRestTemplate() {
        return new RestTemplate(new org.springframework.http.client.HttpComponentsClientHttpRequestFactory());
    }

    private WebSocketStompClient buildClient() {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        MappingJackson2MessageConverter converter = new MappingJackson2MessageConverter();
        converter.getObjectMapper().findAndRegisterModules();
        client.setMessageConverter(converter);
        return client;
    }

    private StompSession connect(WebSocketStompClient client, int port, String token) throws Exception {
        StompHeaders headers = new StompHeaders();
        headers.add("Authorization", "Bearer " + token);
        StompSessionHandler handler = new StompSessionHandlerAdapter() {};
        return client.connectAsync("ws://localhost:" + port + "/ws",
                        new WebSocketHttpHeaders(), headers, handler)
                .get(5, TimeUnit.SECONDS);
    }

    private StompFrameHandler frameHandler(BlockingQueue<WsMessageEnvelope> inbox) {
        return new StompFrameHandler() {
            @Override public Type getPayloadType(StompHeaders headers) { return WsMessageEnvelope.class; }
            @Override public void handleFrame(StompHeaders headers, Object payload) {
                inbox.add((WsMessageEnvelope) payload);
            }
        };
    }

    private String registerAndToken(RestTemplate http, String base, String username, String email) {
        RegisterRequest body = new RegisterRequest(email, username, "supersecret123");
        HttpHeaders h = jsonHeaders();
        ResponseEntity<AuthResponse> r = http.postForEntity(base + "/auth/register",
                new org.springframework.http.HttpEntity<>(body, h), AuthResponse.class);
        return r.getBody().accessToken();
    }

    private RoomResponse createRoom(RestTemplate http, String base, String token, String name, RoomVisibility vis) {
        CreateRoomRequest body = new CreateRoomRequest(name, null, vis);
        HttpHeaders h = bearerJson(token);
        return http.postForEntity(base + "/rooms",
                new org.springframework.http.HttpEntity<>(body, h), RoomResponse.class).getBody();
    }

    private void joinRoom(RestTemplate http, String base, String token, UUID roomId) {
        http.postForEntity(base + "/rooms/" + roomId + "/join",
                new org.springframework.http.HttpEntity<>("", bearerJson(token)), Void.class);
    }

    private MessageResponse sendMessage(RestTemplate http, String base, String token, UUID conversationId, String content) {
        SendMessageRequest body = new SendMessageRequest(content, null);
        return http.postForEntity(base + "/conversations/" + conversationId + "/messages",
                new org.springframework.http.HttpEntity<>(body, bearerJson(token)), MessageResponse.class).getBody();
    }

    private void editMessage(RestTemplate http, String base, String token, UUID messageId, String content) {
        http.exchange(base + "/messages/" + messageId,
                org.springframework.http.HttpMethod.PATCH,
                new org.springframework.http.HttpEntity<>(new EditMessageRequest(content), bearerJson(token)),
                MessageResponse.class);
    }

    private void deleteMessage(RestTemplate http, String base, String token, UUID messageId) {
        http.exchange(base + "/messages/" + messageId,
                org.springframework.http.HttpMethod.DELETE,
                new org.springframework.http.HttpEntity<>(bearerJson(token)), Void.class);
    }

    private HttpHeaders jsonHeaders() {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        return h;
    }

    private HttpHeaders bearerJson(String token) {
        HttpHeaders h = jsonHeaders();
        h.setBearerAuth(token);
        return h;
    }

    private static String suffix() {
        return Long.toString(System.nanoTime() % 1_000_000L);
    }

    private void stubMail() {
        Session session = Session.getInstance(new Properties());
        org.mockito.Mockito.when(mailSender.createMimeMessage())
                .thenAnswer(inv -> new MimeMessage(session));
    }
}
