package com.chatify.friendship;

import com.chatify.auth.dto.AuthResponse;
import com.chatify.auth.dto.RegisterRequest;
import com.chatify.conversation.dto.ConversationView;
import com.chatify.friendship.dto.BlockResponse;
import com.chatify.friendship.dto.FriendshipResponse;
import com.chatify.message.dto.MessageResponse;
import com.chatify.message.dto.SendMessageRequest;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class FriendshipIT {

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
    void requestAcceptDmThenBlockFreezesFurtherSends() throws Exception {
        stubMail();
        String alice = token("friAlice", "frialice@f.local");
        String bob = token("friBob", "fribob@f.local");
        UUID aliceId = userId(alice);
        UUID bobId = userId(bob);

        // Pre-friendship: DM send is forbidden
        UUID dmId = resolveDm(alice, "friBob");
        mvc.perform(post("/conversations/" + dmId + "/messages")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new SendMessageRequest("hi bob", null))))
                .andExpect(status().isForbidden());

        // Alice → Bob friend request
        mvc.perform(post("/friendships")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "friBob", "message", "hey"))))
                .andExpect(status().isCreated());

        // Bob sees one incoming pending
        List<FriendshipResponse> incoming = getList(bob, "/friendships/pending", FriendshipResponse.class);
        assertThat(incoming).hasSize(1);
        assertThat(incoming.get(0).otherUserId()).isEqualTo(aliceId);
        assertThat(incoming.get(0).direction()).isEqualTo(FriendshipResponse.Direction.INCOMING);
        assertThat(incoming.get(0).requestMessage()).isEqualTo("hey");

        // Alice cannot accept her own outgoing request
        mvc.perform(post("/friendships/" + bobId + "/accept")
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isForbidden());

        // Bob accepts
        mvc.perform(post("/friendships/" + aliceId + "/accept")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());

        // Both sides now see a MUTUAL friendship
        List<FriendshipResponse> aliceFriends = getList(alice, "/friendships", FriendshipResponse.class);
        assertThat(aliceFriends).extracting(FriendshipResponse::otherUserId).contains(bobId);
        assertThat(aliceFriends.get(0).direction()).isEqualTo(FriendshipResponse.Direction.MUTUAL);

        // DM send now succeeds
        MvcResult sendResult = mvc.perform(post("/conversations/" + dmId + "/messages")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new SendMessageRequest("hi bob", null))))
                .andExpect(status().isCreated())
                .andReturn();
        MessageResponse msg = json.readValue(sendResult.getResponse().getContentAsString(), MessageResponse.class);
        assertThat(msg.content()).isEqualTo("hi bob");

        // Bob blocks Alice → friendship is wiped
        mvc.perform(post("/blocks/" + aliceId)
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isCreated());
        List<FriendshipResponse> bobFriends = getList(bob, "/friendships", FriendshipResponse.class);
        assertThat(bobFriends).isEmpty();
        List<BlockResponse> bobBlocks = getList(bob, "/blocks", BlockResponse.class);
        assertThat(bobBlocks).extracting(BlockResponse::blockedUserId).containsExactly(aliceId);

        // New DM send from alice → 403 (block in place)
        mvc.perform(post("/conversations/" + dmId + "/messages")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new SendMessageRequest("still there?", null))))
                .andExpect(status().isForbidden());

        // But existing history remains readable to both parties
        mvc.perform(get("/conversations/" + dmId + "/messages")
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk());
        mvc.perform(get("/conversations/" + dmId + "/messages")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());

        // Alice also cannot send a new friend request while blocked
        mvc.perform(post("/friendships")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "friBob"))))
                .andExpect(status().isForbidden());

        // Bob unblocks
        mvc.perform(delete("/blocks/" + aliceId)
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isNoContent());

        // Unblocking does NOT restore the friendship — DM send still 403
        mvc.perform(post("/conversations/" + dmId + "/messages")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new SendMessageRequest("friends again?", null))))
                .andExpect(status().isForbidden());

        // But a fresh friend request is allowed again (block is gone)
        mvc.perform(post("/friendships")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "friBob"))))
                .andExpect(status().isCreated());
    }

    @Test
    void duplicateRequestsAndSelfActionsRejected() throws Exception {
        stubMail();
        String alice = token("dupAlice", "dupalice@f.local");
        String bob = token("dupBob", "dupbob@f.local");

        // self-friend rejected
        mvc.perform(post("/friendships")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "dupAlice"))))
                .andExpect(status().isBadRequest());

        // first request ok
        mvc.perform(post("/friendships")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "dupBob"))))
                .andExpect(status().isCreated());

        // duplicate pending → 409
        mvc.perform(post("/friendships")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", "dupBob"))))
                .andExpect(status().isConflict());

        // Alice removes (cancels) the pending request
        mvc.perform(delete("/friendships/" + userId(bob))
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isNoContent());

        // Self-block rejected
        mvc.perform(post("/blocks/" + userId(alice))
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isBadRequest());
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

    private UUID resolveDm(String token, String otherUsername) throws Exception {
        MvcResult r = mvc.perform(post("/dm/" + otherUsername).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return json.readValue(r.getResponse().getContentAsString(), ConversationView.class).id();
    }

    private <T> List<T> getList(String token, String path, Class<T> type) throws Exception {
        MvcResult r = mvc.perform(get(path).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return json.readValue(r.getResponse().getContentAsString(),
                json.getTypeFactory().constructCollectionType(List.class, type));
    }

    private void stubMail() {
        Session session = Session.getInstance(new Properties());
        org.mockito.Mockito.when(mailSender.createMimeMessage())
                .thenAnswer(inv -> new MimeMessage(session));
    }
}
