package com.chatify.presence;

import com.chatify.auth.dto.AuthResponse;
import com.chatify.auth.dto.RegisterRequest;
import com.chatify.presence.dto.PresenceEvent;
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
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.lang.reflect.Type;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class PresenceIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProps(DynamicPropertyRegistry r) {
        r.add("spring.data.redis.host", redis::getHost);
        r.add("spring.data.redis.port", redis::getFirstMappedPort);
    }

    @MockBean JavaMailSender mailSender;

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired PresenceAggregator aggregator;

    @Test
    void heartbeatMakesObserverSeeOnlineThenOfflineOnDisconnect() throws Exception {
        stubMail();
        RestTemplate http = new RestTemplate();
        String base = "http://localhost:" + port;

        String alice = registerAndToken(http, base, "presAlice", "presalice@p.l");
        String bob = registerAndToken(http, base, "presBob", "presbob@p.l");
        UUID aliceId = userId(alice);

        // Share a conversation so bob observes alice's presence
        RoomResponse room = createRoom(http, base, alice, "presroom" + suffix(), RoomVisibility.PUBLIC);
        joinRoom(http, base, bob, room.id());

        WebSocketStompClient client = buildClient();

        BlockingQueue<PresenceEvent> bobInbox = new LinkedBlockingQueue<>();
        StompSession bobSession = connect(client, port, bob);
        bobSession.subscribe("/topic/presence." + aliceId, frameHandler(bobInbox));

        // Alice connects + heartbeats
        StompSession aliceSession = connect(client, port, alice);
        aliceSession.send("/app/presence.heartbeat", null);

        // Force-run the aggregator so tests don't wait on the schedule
        waitShort();
        aggregator.drainAndPublish();

        PresenceEvent online = bobInbox.poll(5, TimeUnit.SECONDS);
        assertThat(online).isNotNull();
        assertThat(online.state()).isEqualTo(PresenceState.ONLINE);
        assertThat(online.username()).isEqualTo("presAlice");

        // Alice disconnects → dirty set gets the user, aggregator flips state to OFFLINE
        aliceSession.disconnect();
        waitShort();
        aggregator.drainAndPublish();

        PresenceEvent offline = bobInbox.poll(5, TimeUnit.SECONDS);
        assertThat(offline).isNotNull();
        assertThat(offline.state()).isEqualTo(PresenceState.OFFLINE);

        try { bobSession.disconnect(); } catch (Exception ignored) {}
    }

    @Test
    void noObserversNoBroadcast() throws Exception {
        stubMail();
        RestTemplate http = new RestTemplate();
        String base = "http://localhost:" + port;

        // Solo user with no shared conversations — no observers, so the
        // broadcaster short-circuits and nothing lands on the topic.
        String carol = registerAndToken(http, base, "presCarol", "prescarol@p.l");
        UUID carolId = userId(carol);

        WebSocketStompClient client = buildClient();
        StompSession carolSession = connect(client, port, carol);

        BlockingQueue<PresenceEvent> inbox = new LinkedBlockingQueue<>();
        carolSession.subscribe("/topic/presence." + carolId, frameHandler(inbox));

        carolSession.send("/app/presence.heartbeat", null);
        waitShort();
        aggregator.drainAndPublish();

        PresenceEvent received = inbox.poll(1, TimeUnit.SECONDS);
        assertThat(received).isNull();

        try { carolSession.disconnect(); } catch (Exception ignored) {}
    }

    // -------- helpers --------

    private static void waitShort() throws InterruptedException {
        Thread.sleep(300); // give the SEND frame a beat to hit the handler before we tick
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
        return client.connectAsync("ws://localhost:" + port + "/ws",
                        new WebSocketHttpHeaders(), headers, new StompSessionHandlerAdapter() {})
                .get(5, TimeUnit.SECONDS);
    }

    private StompFrameHandler frameHandler(BlockingQueue<PresenceEvent> inbox) {
        return new StompFrameHandler() {
            @Override public Type getPayloadType(StompHeaders headers) { return PresenceEvent.class; }
            @Override public void handleFrame(StompHeaders headers, Object payload) {
                inbox.add((PresenceEvent) payload);
            }
        };
    }

    private UUID userId(String token) throws Exception {
        String payload = token.split("\\.")[1];
        byte[] decoded = java.util.Base64.getUrlDecoder().decode(payload);
        return UUID.fromString(json.readTree(new String(decoded)).get("sub").asText());
    }

    private String registerAndToken(RestTemplate http, String base, String username, String email) {
        RegisterRequest body = new RegisterRequest(email, username, "supersecret123");
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        return http.postForEntity(base + "/auth/register",
                new org.springframework.http.HttpEntity<>(body, h), AuthResponse.class).getBody().accessToken();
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

    private HttpHeaders bearerJson(String token) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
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
