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
import org.springframework.data.redis.core.StringRedisTemplate;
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
import java.time.Instant;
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
    @Autowired StringRedisTemplate redisTemplate;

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

        // Alice disconnects → tab removal is scheduled after the grace window.
        // Ticking before the grace expires must NOT flip state (tests the
        // flicker-suppression added in M6.1).
        aliceSession.disconnect();
        waitShort();
        aggregator.drainAndPublish();
        PresenceEvent premature = bobInbox.poll(1, TimeUnit.SECONDS);
        assertThat(premature).isNull();

        // After the grace expires the tab is gone → next tick flips to OFFLINE.
        Thread.sleep(4_000);
        aggregator.drainAndPublish();

        PresenceEvent offline = bobInbox.poll(5, TimeUnit.SECONDS);
        assertThat(offline).isNotNull();
        assertThat(offline.state()).isEqualTo(PresenceState.OFFLINE);

        try { bobSession.disconnect(); } catch (Exception ignored) {}
    }

    @Test
    void soloUserReceivesOwnOnlineEventOnFirstHeartbeat() throws Exception {
        // Regression: previously the broadcaster short-circuited when no
        // *other* observers existed, which broke self-observation for a user
        // subscribed to their own presence topic.
        stubMail();
        RestTemplate http = new RestTemplate();
        String base = "http://localhost:" + port;

        String carol = registerAndToken(http, base, "presCarol", "prescarol@p.l");
        UUID carolId = userId(carol);

        WebSocketStompClient client = buildClient();
        StompSession carolSession = connect(client, port, carol);

        BlockingQueue<PresenceEvent> inbox = new LinkedBlockingQueue<>();
        carolSession.subscribe("/topic/presence." + carolId, frameHandler(inbox));

        carolSession.send("/app/presence.heartbeat", null);
        waitShort();
        aggregator.drainAndPublish();

        PresenceEvent received = inbox.poll(5, TimeUnit.SECONDS);
        assertThat(received).isNotNull();
        assertThat(received.state()).isEqualTo(PresenceState.ONLINE);
        assertThat(received.username()).isEqualTo("presCarol");

        try { carolSession.disconnect(); } catch (Exception ignored) {}
    }

    @Test
    void heartbeatBroadcastsOnlineWithoutWaitingForAggregatorTick() throws Exception {
        // Push-on-heartbeat path: the STOMP heartbeat handler calls
        // evaluateAndBroadcast synchronously so observers flip to ONLINE
        // within the §3.2 <2 s latency budget without a manual drain. This
        // differs from heartbeatMakesObserverSeeOnlineThenOfflineOnDisconnect
        // which force-ticks for deterministic timing.
        stubMail();
        RestTemplate http = new RestTemplate();
        String base = "http://localhost:" + port;

        String eve = registerAndToken(http, base, "presEve", "preseve@p.l");
        String frank = registerAndToken(http, base, "presFrank", "presfrank@p.l");
        UUID eveId = userId(eve);

        RoomResponse room = createRoom(http, base, eve, "presroom" + suffix(), RoomVisibility.PUBLIC);
        joinRoom(http, base, frank, room.id());

        WebSocketStompClient client = buildClient();

        BlockingQueue<PresenceEvent> frankInbox = new LinkedBlockingQueue<>();
        StompSession frankSession = connect(client, port, frank);
        frankSession.subscribe("/topic/presence." + eveId, frameHandler(frankInbox));

        StompSession eveSession = connect(client, port, eve);
        eveSession.send("/app/presence.heartbeat", null);

        // Must arrive within 2 s — no aggregator.drainAndPublish() here.
        PresenceEvent online = frankInbox.poll(2, TimeUnit.SECONDS);
        assertThat(online).isNotNull();
        assertThat(online.state()).isEqualTo(PresenceState.ONLINE);
        assertThat(online.username()).isEqualTo("presEve");

        try { eveSession.disconnect(); } catch (Exception ignored) {}
        try { frankSession.disconnect(); } catch (Exception ignored) {}
    }

    @Test
    void pageRefreshFromNewSessionRebroadcastsCurrentState() throws Exception {
        // Regression: on refresh, the old STOMP session's tab entry remains in
        // the hash for the disconnect-grace window (~3 s) so a naive
        // `HLEN == 0` check does NOT treat the new session's first heartbeat
        // as a 0→1 transition. That left `presence:state:{id}` at the pre-
        // refresh ONLINE and the dedupe in evaluateAndBroadcast suppressed the
        // broadcast — so the freshly-mounted frontend (empty presenceStore)
        // never received an event and every dot rendered OFFLINE. The Lua
        // script now keys the state-cache DEL on a per-session HEXISTS so any
        // brand-new sessionId forces a broadcast.
        stubMail();
        RestTemplate http = new RestTemplate();
        String base = "http://localhost:" + port;

        String refreshUser = registerAndToken(http, base, "presRefresh", "presrefresh@p.l");
        String mallory = registerAndToken(http, base, "presMallory", "presmallory@p.l");
        UUID refreshId = userId(refreshUser);

        RoomResponse room = createRoom(http, base, refreshUser, "presroom" + suffix(), RoomVisibility.PUBLIC);
        joinRoom(http, base, mallory, room.id());

        WebSocketStompClient client = buildClient();

        BlockingQueue<PresenceEvent> malloryInbox = new LinkedBlockingQueue<>();
        StompSession mallorySession = connect(client, port, mallory);
        mallorySession.subscribe("/topic/presence." + refreshId, frameHandler(malloryInbox));

        // First session: user goes ONLINE.
        StompSession sessionA = connect(client, port, refreshUser);
        sessionA.send("/app/presence.heartbeat", null);

        PresenceEvent first = malloryInbox.poll(2, TimeUnit.SECONDS);
        assertThat(first).isNotNull();
        assertThat(first.state()).isEqualTo(PresenceState.ONLINE);

        // Second session (simulates a page refresh): the old session is still
        // in the hash because its grace-window removal hasn't fired. The
        // new-session heartbeat must re-broadcast ONLINE so a refreshed
        // observer with an empty store can re-seed.
        StompSession sessionB = connect(client, port, refreshUser);
        sessionB.send("/app/presence.heartbeat", null);

        PresenceEvent second = malloryInbox.poll(2, TimeUnit.SECONDS);
        assertThat(second).isNotNull();
        assertThat(second.state()).isEqualTo(PresenceState.ONLINE);

        try { sessionA.disconnect(); } catch (Exception ignored) {}
        try { sessionB.disconnect(); } catch (Exception ignored) {}
        try { mallorySession.disconnect(); } catch (Exception ignored) {}
    }

    @Test
    void idleUserAppearsAsAfkToObservers() throws Exception {
        // §2.2.2 "a user is considered AFK if they have not interacted with
        // any of their open browser tabs for more than 1 minute". The frontend
        // keeps beating after the user goes idle — beats with {"active":false}
        // prove the tab is alive (so we don't go OFFLINE, §2.2.3 / §5) but do
        // not refresh the per-tab activeAt. The backend must flip ONLINE → AFK
        // on the next tick without any WS disconnect.
        stubMail();
        RestTemplate http = new RestTemplate();
        String base = "http://localhost:" + port;

        String sender = registerAndToken(http, base, "presIdle", "presidle@p.l");
        String watcher = registerAndToken(http, base, "presWatcher", "preswatcher@p.l");
        UUID senderId = userId(sender);

        RoomResponse room = createRoom(http, base, sender, "presroom" + suffix(), RoomVisibility.PUBLIC);
        joinRoom(http, base, watcher, room.id());

        WebSocketStompClient client = buildClient();

        BlockingQueue<PresenceEvent> watcherInbox = new LinkedBlockingQueue<>();
        StompSession watcherSession = connect(client, port, watcher);
        watcherSession.subscribe("/topic/presence." + senderId, frameHandler(watcherInbox));

        StompSession senderSession = connect(client, port, sender);

        // First beat: active → ONLINE.
        senderSession.send("/app/presence.heartbeat", activePayload(true));
        PresenceEvent first = watcherInbox.poll(2, TimeUnit.SECONDS);
        assertThat(first).isNotNull();
        assertThat(first.state()).isEqualTo(PresenceState.ONLINE);

        // Rewrite the tab's activeAt to something past the 60 s threshold so
        // the next active=false beat (which preserves prior activeAt) leaves
        // activeAt stale. We could wait 61 real seconds, but that's exactly
        // the kind of flake this helper sidesteps deterministically.
        backdateTabActiveAt(senderId, 120);

        // Second beat: inactive → preserves the (now stale) activeAt → AFK.
        senderSession.send("/app/presence.heartbeat", activePayload(false));

        PresenceEvent second = watcherInbox.poll(3, TimeUnit.SECONDS);
        assertThat(second).isNotNull();
        assertThat(second.state()).isEqualTo(PresenceState.AFK);

        try { senderSession.disconnect(); } catch (Exception ignored) {}
        try { watcherSession.disconnect(); } catch (Exception ignored) {}
    }

    @Test
    void idleUserStaysAfkNotOfflineWhileTabIsOpen() throws Exception {
        // §5 "a user is considered offline only when they have no open browser
        // tabs with the application". The old code let idle heartbeats stop
        // entirely, so the Redis hash TTL'd out and the user flipped OFFLINE.
        // Under the new semantics beats continue while idle and the state must
        // stay at AFK indefinitely (we check across two aggregator ticks).
        stubMail();
        RestTemplate http = new RestTemplate();
        String base = "http://localhost:" + port;

        String idler = registerAndToken(http, base, "presIdler", "presidler@p.l");
        String peer = registerAndToken(http, base, "presPeer", "prespeer@p.l");
        UUID idlerId = userId(idler);

        RoomResponse room = createRoom(http, base, idler, "presroom" + suffix(), RoomVisibility.PUBLIC);
        joinRoom(http, base, peer, room.id());

        WebSocketStompClient client = buildClient();

        BlockingQueue<PresenceEvent> peerInbox = new LinkedBlockingQueue<>();
        StompSession peerSession = connect(client, port, peer);
        peerSession.subscribe("/topic/presence." + idlerId, frameHandler(peerInbox));

        StompSession idlerSession = connect(client, port, idler);
        idlerSession.send("/app/presence.heartbeat", activePayload(true));
        assertThat(peerInbox.poll(2, TimeUnit.SECONDS)).isNotNull(); // ONLINE

        backdateTabActiveAt(idlerId, 120);
        idlerSession.send("/app/presence.heartbeat", activePayload(false));

        PresenceEvent afk = peerInbox.poll(3, TimeUnit.SECONDS);
        assertThat(afk).isNotNull();
        assertThat(afk.state()).isEqualTo(PresenceState.AFK);

        // Drive a couple more idle beats across the next aggregator ticks and
        // confirm we never see OFFLINE as long as the WS is alive.
        idlerSession.send("/app/presence.heartbeat", activePayload(false));
        waitShort();
        aggregator.drainAndPublish();
        idlerSession.send("/app/presence.heartbeat", activePayload(false));
        waitShort();
        aggregator.drainAndPublish();

        PresenceEvent unexpected = peerInbox.poll(1, TimeUnit.SECONDS);
        assertThat(unexpected).isNull(); // no state change → no further event

        try { idlerSession.disconnect(); } catch (Exception ignored) {}
        try { peerSession.disconnect(); } catch (Exception ignored) {}
    }

    /**
     * Directly rewrites every tab entry in the user's presence hash so its
     * {@code activeAt} is {@code secondsAgo} in the past while {@code beatAt}
     * stays fresh. Cheap way to simulate "user went idle a minute ago" in the
     * same run without real-time delays.
     */
    private void backdateTabActiveAt(UUID userId, long secondsAgo) {
        String key = "presence:user:" + userId;
        long now = Instant.now().getEpochSecond();
        long active = now - secondsAgo;
        var entries = redisTemplate.opsForHash().entries(key);
        for (var e : entries.entrySet()) {
            redisTemplate.opsForHash().put(key, e.getKey().toString(), now + ":" + active);
        }
    }

    private java.util.Map<String, Object> activePayload(boolean active) {
        // The test client's MappingJackson2MessageConverter will serialize the
        // Map to JSON bytes; sending a raw byte[] would be base64-encoded by
        // Jackson and break server-side parsing.
        return java.util.Map.of("active", active);
    }

    @Test
    void staleLastPublishedStateDoesNotSuppressFreshLoginBroadcast() throws Exception {
        // Regression: if a prior session crashed abruptly, the
        // `presence:state:{userId}` key could linger on ONLINE while the tabs
        // hash had already TTL'd. On next login the aggregator would derive
        // ONLINE, see last-published==ONLINE, and skip the broadcast — so the
        // UI, hydrated from the pre-heartbeat snapshot of OFFLINE, stayed
        // stuck. recordHeartbeat now clears the stale state key on the 0→1
        // tab transition so the next tick is guaranteed to broadcast.
        stubMail();
        RestTemplate http = new RestTemplate();
        String base = "http://localhost:" + port;

        String dave = registerAndToken(http, base, "presDave", "presdave@p.l");
        UUID daveId = userId(dave);

        redisTemplate.opsForValue().set("presence:state:" + daveId, PresenceState.ONLINE.name());

        WebSocketStompClient client = buildClient();
        StompSession daveSession = connect(client, port, dave);
        BlockingQueue<PresenceEvent> inbox = new LinkedBlockingQueue<>();
        daveSession.subscribe("/topic/presence." + daveId, frameHandler(inbox));

        daveSession.send("/app/presence.heartbeat", null);
        waitShort();
        aggregator.drainAndPublish();

        PresenceEvent received = inbox.poll(5, TimeUnit.SECONDS);
        assertThat(received).isNotNull();
        assertThat(received.state()).isEqualTo(PresenceState.ONLINE);

        try { daveSession.disconnect(); } catch (Exception ignored) {}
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
