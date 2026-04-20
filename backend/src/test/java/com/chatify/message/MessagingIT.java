package com.chatify.message;

import com.chatify.auth.dto.AuthResponse;
import com.chatify.auth.dto.RegisterRequest;
import com.chatify.conversation.ConversationType;
import com.chatify.conversation.ParticipantRole;
import com.chatify.conversation.dto.ConversationSummary;
import com.chatify.conversation.dto.ConversationView;
import com.chatify.message.dto.EditMessageRequest;
import com.chatify.message.dto.MessageResponse;
import com.chatify.message.dto.SendMessageRequest;
import com.chatify.room.RoomVisibility;
import com.chatify.room.dto.CreateRoomRequest;
import com.chatify.room.dto.RoleUpdateRequest;
import com.chatify.room.dto.RoomResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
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
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class MessagingIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @MockBean JavaMailSender mailSender;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void roomMessagingWithPaginationEditDeleteReplyAndUnread() throws Exception {
        stubMail();
        String alice = token("alice", "alice@m.local");
        String bob = token("bob", "bob@m.local");
        UUID aliceId = userId(alice);
        UUID bobId = userId(bob);

        // alice creates a room, bob joins
        RoomResponse room = createRoom(alice, "messaging1", "main", RoomVisibility.PUBLIC);
        mvc.perform(post("/rooms/" + room.id() + "/join").header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());

        // send 75 messages alternating sender
        for (int i = 0; i < 75; i++) {
            String tok = (i % 2 == 0) ? alice : bob;
            sendMessage(tok, room.id(), "msg-" + i, null);
        }

        // history: first page newest 50
        MvcResult page1Result = mvc.perform(get("/conversations/" + room.id() + "/messages?size=50")
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk()).andReturn();
        List<MessageResponse> page1 = readList(page1Result, MessageResponse.class);
        assertThat(page1).hasSize(50);
        // newest first: msg-74 ... msg-25
        assertThat(page1.get(0).content()).isEqualTo("msg-74");
        assertThat(page1.get(49).content()).isEqualTo("msg-25");

        // next page via before= oldest-of-page1
        UUID cursor = page1.get(49).id();
        MvcResult page2Result = mvc.perform(get("/conversations/" + room.id() + "/messages?size=50&before=" + cursor)
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk()).andReturn();
        List<MessageResponse> page2 = readList(page2Result, MessageResponse.class);
        assertThat(page2).hasSize(25);
        assertThat(page2.get(0).content()).isEqualTo("msg-24");
        assertThat(page2.get(24).content()).isEqualTo("msg-0");

        // reply-to
        MessageResponse target = page1.get(10); // some message by bob or alice
        MessageResponse replyMsg = sendMessage(alice, room.id(), "replying to you", target.id());
        assertThat(replyMsg.replyTo()).isNotNull();
        assertThat(replyMsg.replyTo().id()).isEqualTo(target.id());
        assertThat(replyMsg.replyTo().snippet()).isEqualTo(target.content());

        // author edits own message
        MessageResponse edited = editMessage(alice, replyMsg.id(), "edited content");
        assertThat(edited.edited()).isTrue();
        assertThat(edited.content()).isEqualTo("edited content");

        // non-author cannot edit
        mvc.perform(patch("/messages/" + replyMsg.id())
                        .header("Authorization", "Bearer " + bob)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new EditMessageRequest("hacked"))))
                .andExpect(status().isForbidden());

        // admin delete: alice (owner) can delete bob's message
        MessageResponse bobMsg = page1.stream().filter(m -> bobId.equals(m.senderId())).findFirst().orElseThrow();
        mvc.perform(delete("/messages/" + bobMsg.id()).header("Authorization", "Bearer " + alice))
                .andExpect(status().isNoContent());

        // reply-to-after-delete: send another reply to the now-soft-deleted message
        MessageResponse replyAfterDelete = sendMessage(alice, room.id(), "replying to deleted", bobMsg.id());
        assertThat(replyAfterDelete.replyTo()).isNotNull();
        assertThat(replyAfterDelete.replyTo().deleted()).isTrue();
        assertThat(replyAfterDelete.replyTo().snippet()).isNull();

        // history shows deleted message as placeholder
        MvcResult latestResult = mvc.perform(get("/conversations/" + room.id() + "/messages?size=100")
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk()).andReturn();
        List<MessageResponse> latest = readList(latestResult, MessageResponse.class);
        MessageResponse deletedInFeed = latest.stream().filter(m -> m.id().equals(bobMsg.id())).findFirst().orElseThrow();
        assertThat(deletedInFeed.deleted()).isTrue();
        assertThat(deletedInFeed.content()).isNull();

        // 3 KB limit: send a message just over the limit
        String tooBig = "x".repeat(3073);
        mvc.perform(post("/conversations/" + room.id() + "/messages")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new SendMessageRequest(tooBig, null))))
                .andExpect(status().isBadRequest());

        // unread: bob sees N+ unread until he marks read
        MvcResult viewResult = mvc.perform(get("/conversations/" + room.id())
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk()).andReturn();
        ConversationView beforeRead = json.readValue(viewResult.getResponse().getContentAsString(), ConversationView.class);
        assertThat(beforeRead.unreadCount()).isGreaterThan(0);

        // bob marks read up to newest
        mvc.perform(post("/conversations/" + room.id() + "/read")
                        .header("Authorization", "Bearer " + bob)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());

        MvcResult viewAfterResult = mvc.perform(get("/conversations/" + room.id())
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk()).andReturn();
        ConversationView afterRead = json.readValue(viewAfterResult.getResponse().getContentAsString(), ConversationView.class);
        assertThat(afterRead.unreadCount()).isEqualTo(0);
    }

    @Test
    void dmLazyCreationAndAuthorDeleteOnly() throws Exception {
        stubMail();
        String alice = token("dmAlice", "dmalice@m.local");
        String bob = token("dmBob", "dmbob@m.local");
        UUID aliceId = userId(alice);
        UUID bobId = userId(bob);

        // POST /dm/{username} creates the conversation
        MvcResult dmResult = mvc.perform(post("/dm/dmBob").header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk()).andReturn();
        ConversationView dm = json.readValue(dmResult.getResponse().getContentAsString(), ConversationView.class);
        assertThat(dm.type()).isEqualTo(ConversationType.PERSONAL);
        assertThat(dm.dm().otherUserId()).isEqualTo(bobId);
        UUID dmId = dm.id();

        // calling it again returns the same conversation
        MvcResult dm2Result = mvc.perform(post("/dm/dmBob").header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk()).andReturn();
        ConversationView dm2 = json.readValue(dm2Result.getResponse().getContentAsString(), ConversationView.class);
        assertThat(dm2.id()).isEqualTo(dmId);

        // and from bob's side too (same canonical pair)
        MvcResult fromBobResult = mvc.perform(post("/dm/dmAlice").header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk()).andReturn();
        ConversationView fromBob = json.readValue(fromBobResult.getResponse().getContentAsString(), ConversationView.class);
        assertThat(fromBob.id()).isEqualTo(dmId);

        // cannot DM self
        mvc.perform(post("/dm/dmAlice").header("Authorization", "Bearer " + alice))
                .andExpect(status().isBadRequest());

        // M7: DM send now requires mutual friendship. Establish it first.
        mvc.perform(post("/friendships")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "dmBob"))))
                .andExpect(status().isCreated());
        mvc.perform(post("/friendships/" + aliceId + "/accept")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());

        // send a message
        MessageResponse msg = sendMessage(alice, dmId, "hi bob", null);
        assertThat(msg.senderId()).isEqualTo(aliceId);

        // bob CANNOT delete alice's message in a DM (no admins in personal chats)
        mvc.perform(delete("/messages/" + msg.id()).header("Authorization", "Bearer " + bob))
                .andExpect(status().isForbidden());

        // alice (author) can delete
        mvc.perform(delete("/messages/" + msg.id()).header("Authorization", "Bearer " + alice))
                .andExpect(status().isNoContent());

        // /users/me/conversations shows both of alice's conversations (room from prior test isolated since each test has its own container)
        MvcResult myConvsResult = mvc.perform(get("/users/me/conversations")
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk()).andReturn();
        List<ConversationSummary> summaries = readList(myConvsResult, ConversationSummary.class);
        assertThat(summaries).extracting(ConversationSummary::id).contains(dmId);
    }

    @Test
    void nonMemberCannotReadOrSend() throws Exception {
        stubMail();
        String alice = token("nmAlice", "nmalice@m.local");
        String bob = token("nmBob", "nmbob@m.local");
        String carol = token("nmCarol", "nmcarol@m.local");

        RoomResponse room = createRoom(alice, "private" + suffix(), null, RoomVisibility.PRIVATE);

        // carol not a member → 404 on view, 403 on send/history
        mvc.perform(get("/conversations/" + room.id())
                        .header("Authorization", "Bearer " + carol))
                .andExpect(status().isNotFound());

        mvc.perform(post("/conversations/" + room.id() + "/messages")
                        .header("Authorization", "Bearer " + carol)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new SendMessageRequest("hi", null))))
                .andExpect(status().isForbidden());

        mvc.perform(get("/conversations/" + room.id() + "/messages")
                        .header("Authorization", "Bearer " + carol))
                .andExpect(status().isForbidden());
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

    private RoomResponse createRoom(String token, String name, String description, RoomVisibility visibility) throws Exception {
        MvcResult r = mvc.perform(post("/rooms")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new CreateRoomRequest(name, description, visibility))))
                .andExpect(status().isCreated())
                .andReturn();
        return json.readValue(r.getResponse().getContentAsString(), RoomResponse.class);
    }

    private MessageResponse sendMessage(String token, UUID conversationId, String content, UUID replyTo) throws Exception {
        MvcResult r = mvc.perform(post("/conversations/" + conversationId + "/messages")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new SendMessageRequest(content, replyTo))))
                .andExpect(status().isCreated())
                .andReturn();
        return json.readValue(r.getResponse().getContentAsString(), MessageResponse.class);
    }

    private MessageResponse editMessage(String token, UUID messageId, String content) throws Exception {
        MvcResult r = mvc.perform(patch("/messages/" + messageId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new EditMessageRequest(content))))
                .andExpect(status().isOk())
                .andReturn();
        return json.readValue(r.getResponse().getContentAsString(), MessageResponse.class);
    }

    private <T> List<T> readList(MvcResult result, Class<T> type) throws Exception {
        return json.readValue(result.getResponse().getContentAsString(),
                json.getTypeFactory().constructCollectionType(List.class, type));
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
