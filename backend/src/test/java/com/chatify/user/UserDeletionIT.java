package com.chatify.user;

import com.chatify.attachment.repository.AttachmentRepository;
import com.chatify.auth.dto.AuthResponse;
import com.chatify.auth.dto.RegisterRequest;
import com.chatify.conversation.dto.ConversationView;
import com.chatify.message.dto.MessageResponse;
import com.chatify.message.dto.SendMessageRequest;
import com.chatify.room.RoomVisibility;
import com.chatify.room.dto.CreateRoomRequest;
import com.chatify.room.dto.RoomResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class UserDeletionIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @TempDir
    static Path tempStorageRoot;

    @DynamicPropertySource
    static void setStoragePath(DynamicPropertyRegistry registry) {
        registry.add("app.attachment.storage-path", () -> tempStorageRoot.toString());
        registry.add("spring.servlet.multipart.location", () -> tempStorageRoot.resolve("tmp").toString());
    }

    @MockBean JavaMailSender mailSender;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AttachmentRepository attachmentRepository;
    @Autowired UserRepository userRepository;

    @Test
    void deleteMeRequiresAuth() throws Exception {
        mvc.perform(delete("/users/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void getMeReturnsProfileAndIs401AfterDelete() throws Exception {
        stubMail();
        String tk = token("getMeAlice", "getmealice@u.l");
        UUID uid = userId(tk);

        MvcResult me = mvc.perform(get("/users/me").header("Authorization", "Bearer " + tk))
                .andExpect(status().isOk())
                .andReturn();
        AuthResponse.UserView view =
                json.readValue(me.getResponse().getContentAsString(), AuthResponse.UserView.class);
        assertThat(view.id()).isEqualTo(uid);
        assertThat(view.username()).isEqualTo("getMeAlice");
        assertThat(view.email()).isEqualTo("getmealice@u.l");

        // delete then reuse the same (still time-valid) JWT
        mvc.perform(delete("/users/me").header("Authorization", "Bearer " + tk))
                .andExpect(status().isNoContent());

        mvc.perform(get("/users/me").header("Authorization", "Bearer " + tk))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void deleteMeClearsRefreshCookie() throws Exception {
        stubMail();
        String tk = token("clearCookieAlice", "clearcookie@u.l");

        MvcResult res = mvc.perform(delete("/users/me").header("Authorization", "Bearer " + tk))
                .andExpect(status().isNoContent())
                .andReturn();
        Cookie cleared = res.getResponse().getCookie("chatify_refresh");
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isZero();
        assertThat(cleared.getValue()).isEmpty();
    }

    @Test
    void ownedRoomAndItsAttachmentsPurgedOnAccountDelete() throws Exception {
        stubMail();
        String alice = token("ownerAlice", "owneralice@u.l");
        String bob = token("ownerBob", "ownerbob@u.l");

        RoomResponse room = createRoom(alice, "owned" + suffix(), RoomVisibility.PUBLIC);
        join(bob, room.id());

        // upload an attachment so we can assert file cleanup
        MockMultipartFile file = new MockMultipartFile("file", "payload.txt", "text/plain",
                "will be purged with owner".getBytes());
        MvcResult up = mvc.perform(multipart("/conversations/" + room.id() + "/messages")
                        .file(file)
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isCreated())
                .andReturn();
        MessageResponse msg = json.readValue(up.getResponse().getContentAsString(), MessageResponse.class);
        UUID attachmentId = msg.attachments().get(0).id();
        Path onDisk = Path.of(attachmentRepository.findById(attachmentId).orElseThrow().getStoredPath());
        assertThat(Files.exists(onDisk)).isTrue();

        // Alice deletes her account
        mvc.perform(delete("/users/me").header("Authorization", "Bearer " + alice))
                .andExpect(status().isNoContent());

        // Room is gone — Bob, a former member, now 404s
        mvc.perform(get("/rooms/" + room.id()).header("Authorization", "Bearer " + bob))
                .andExpect(status().isNotFound());

        // Attachment DB row cascaded away → download 404
        mvc.perform(get("/attachments/" + attachmentId).header("Authorization", "Bearer " + bob))
                .andExpect(status().isNotFound());

        // File unlinked after the RoomDeletedEvent AFTER_COMMIT listener runs
        for (int i = 0; i < 20 && Files.exists(onDisk); i++) {
            Thread.sleep(50);
        }
        assertThat(Files.exists(onDisk))
                .as("attachment file should be unlinked after owner deletes account")
                .isFalse();

        // users row is gone
        assertThat(userRepository.findById(userId(alice))).isEmpty();
    }

    @Test
    void memberOnlyRoomsSurviveWhenMemberDeletes() throws Exception {
        stubMail();
        String alice = token("memAlice", "memalice@u.l");
        String bob = token("memBob", "membob@u.l");

        // Bob owns the room; Alice is a member.
        RoomResponse room = createRoom(bob, "memsurvive" + suffix(), RoomVisibility.PUBLIC);
        join(alice, room.id());

        // Both post a message
        sendText(alice, room.id(), "from alice");
        sendText(bob, room.id(), "from bob");

        // Alice deletes her account
        mvc.perform(delete("/users/me").header("Authorization", "Bearer " + alice))
                .andExpect(status().isNoContent());

        // Room still exists from Bob's perspective, both messages still readable
        mvc.perform(get("/rooms/" + room.id()).header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());
        mvc.perform(get("/conversations/" + room.id() + "/messages")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());
    }

    @Test
    void dmPairWipedButHistorySurvivesForOtherParty() throws Exception {
        stubMail();
        String alice = token("dmAlice", "dmalice@u.l");
        String bob = token("dmBob", "dmbob@u.l");
        UUID aliceId = userId(alice);
        UUID bobId = userId(bob);

        // Friendship required for DM send (M7)
        mvc.perform(post("/friendships")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "dmBob"))))
                .andExpect(status().isCreated());
        mvc.perform(post("/friendships/" + aliceId + "/accept")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());

        UUID dmId = resolveDm(alice, "dmBob");
        sendText(alice, dmId, "hey bob");
        sendText(bob, dmId, "hi alice");

        // Alice deletes her account
        mvc.perform(delete("/users/me").header("Authorization", "Bearer " + alice))
                .andExpect(status().isNoContent());

        // Bob can still load the DM history (his participant row survives)
        mvc.perform(get("/conversations/" + dmId + "/messages")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());

        // Alice's row is gone; Bob's is untouched. The personal_dm_pairs row is
        // cascade-deleted via its FK to users(id), so a subsequent DM attempt
        // between anyone and "dmAlice" would 404 — there is no user to resolve.
        assertThat(userRepository.findById(aliceId)).isEmpty();
        assertThat(userRepository.findById(bobId)).isPresent();
    }

    // -------- helpers --------

    private String token(String username, String email) throws Exception {
        MvcResult r = mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new RegisterRequest(email, username, "supersecret123"))))
                .andExpect(status().isOk())
                .andReturn();
        return json.readValue(r.getResponse().getContentAsString(), AuthResponse.class).accessToken();
    }

    private UUID userId(String token) throws Exception {
        String payload = token.split("\\.")[1];
        byte[] decoded = java.util.Base64.getUrlDecoder().decode(payload);
        return UUID.fromString(json.readTree(new String(decoded)).get("sub").asText());
    }

    private RoomResponse createRoom(String token, String name, RoomVisibility vis) throws Exception {
        MvcResult r = mvc.perform(post("/rooms")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new CreateRoomRequest(name, null, vis))))
                .andExpect(status().isCreated())
                .andReturn();
        return json.readValue(r.getResponse().getContentAsString(), RoomResponse.class);
    }

    private void join(String token, UUID roomId) throws Exception {
        mvc.perform(post("/rooms/" + roomId + "/join").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    private UUID resolveDm(String token, String otherUsername) throws Exception {
        MvcResult r = mvc.perform(post("/dm/" + otherUsername).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return json.readValue(r.getResponse().getContentAsString(), ConversationView.class).id();
    }

    private void sendText(String token, UUID conversationId, String text) throws Exception {
        mvc.perform(post("/conversations/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new SendMessageRequest(text, null))))
                .andExpect(status().isCreated());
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
