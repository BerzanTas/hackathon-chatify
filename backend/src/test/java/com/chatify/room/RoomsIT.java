package com.chatify.room;

import com.chatify.auth.dto.AuthResponse;
import com.chatify.auth.dto.RegisterRequest;
import com.chatify.conversation.ParticipantRole;
import com.chatify.room.dto.BanResponse;
import com.chatify.room.dto.CreateRoomRequest;
import com.chatify.room.dto.InvitationResponse;
import com.chatify.room.dto.InviteUserRequest;
import com.chatify.room.dto.MemberResponse;
import com.chatify.room.dto.RoleUpdateRequest;
import com.chatify.room.dto.RoomCatalogEntry;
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
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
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
class RoomsIT {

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
    void createPublicAndJoinCatalog() throws Exception {
        stubMail();
        String alice = registerAndToken("alice", "alice@example.com");
        String bob = registerAndToken("bob", "bob@example.com");

        // alice creates a public room "general"
        RoomResponse general = createRoom(alice, "general", "General chat", RoomVisibility.PUBLIC);
        assertThat(general.viewerRole()).isEqualTo(ParticipantRole.OWNER);
        assertThat(general.memberCount()).isEqualTo(1);

        // duplicate name → 409
        mvc.perform(post("/rooms")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new CreateRoomRequest("general", null, RoomVisibility.PUBLIC))))
                .andExpect(status().isConflict());

        // bad name → 400
        mvc.perform(post("/rooms")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new CreateRoomRequest("..bad", null, RoomVisibility.PUBLIC))))
                .andExpect(status().isBadRequest());

        // bob can find it in the catalog by search
        MvcResult cat = mvc.perform(get("/rooms/public?q=gen")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk()).andReturn();
        List<RoomCatalogEntry> catalog = json.readValue(
                cat.getResponse().getContentAsString(),
                json.getTypeFactory().constructCollectionType(List.class, RoomCatalogEntry.class));
        assertThat(catalog).extracting(RoomCatalogEntry::name).contains("general");
        assertThat(catalog.stream().filter(e -> e.name().equals("general")).findFirst().orElseThrow().memberCount())
                .isEqualTo(1);

        // bob joins
        mvc.perform(post("/rooms/" + general.id() + "/join")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());

        // members now 2
        MvcResult mem = mvc.perform(get("/rooms/" + general.id() + "/members")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk()).andReturn();
        List<MemberResponse> members = json.readValue(
                mem.getResponse().getContentAsString(),
                json.getTypeFactory().constructCollectionType(List.class, MemberResponse.class));
        assertThat(members).hasSize(2);

        // bob can leave
        mvc.perform(post("/rooms/" + general.id() + "/leave")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isNoContent());

        // alice (owner) cannot leave
        mvc.perform(post("/rooms/" + general.id() + "/leave")
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isBadRequest());
    }

    @Test
    void privateRoomRequiresInvitation() throws Exception {
        stubMail();
        String alice = registerAndToken("priva1alice", "priva1alice@example.com");
        String bob = registerAndToken("priva1bob", "priva1bob@example.com");
        String carol = registerAndToken("priva1carol", "priva1carol@example.com");

        RoomResponse club = createRoom(alice, "club" + suffix(), "Invite-only", RoomVisibility.PRIVATE);

        // private room invisible in public catalog
        MvcResult cat = mvc.perform(get("/rooms/public?q=club")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk()).andReturn();
        List<RoomCatalogEntry> catalog = json.readValue(
                cat.getResponse().getContentAsString(),
                json.getTypeFactory().constructCollectionType(List.class, RoomCatalogEntry.class));
        assertThat(catalog).extracting(RoomCatalogEntry::id).doesNotContain(club.id());

        // bob cannot GET the private room
        mvc.perform(get("/rooms/" + club.id())
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isNotFound());

        // bob cannot join without an invite
        mvc.perform(post("/rooms/" + club.id() + "/join")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isForbidden());

        // alice invites bob
        mvc.perform(post("/rooms/" + club.id() + "/invitations")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new InviteUserRequest("priva1bob"))))
                .andExpect(status().isCreated());

        // bob now sees invitation in /users/me/invitations
        MvcResult inv = mvc.perform(get("/users/me/invitations")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk()).andReturn();
        List<InvitationResponse> myInvites = json.readValue(
                inv.getResponse().getContentAsString(),
                json.getTypeFactory().constructCollectionType(List.class, InvitationResponse.class));
        assertThat(myInvites).extracting(InvitationResponse::roomId).contains(club.id());

        // bob joins → invitation consumed
        mvc.perform(post("/rooms/" + club.id() + "/join")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());
        MvcResult afterJoin = mvc.perform(get("/users/me/invitations")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk()).andReturn();
        List<InvitationResponse> remaining = json.readValue(
                afterJoin.getResponse().getContentAsString(),
                json.getTypeFactory().constructCollectionType(List.class, InvitationResponse.class));
        assertThat(remaining).extracting(InvitationResponse::roomId).doesNotContain(club.id());

        // invite carol then cancel it
        mvc.perform(post("/rooms/" + club.id() + "/invitations")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new InviteUserRequest("priva1carol"))))
                .andExpect(status().isCreated());
        UUID carolId = currentUserId(carol);
        mvc.perform(delete("/rooms/" + club.id() + "/invitations/" + carolId)
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isNoContent());
        mvc.perform(post("/rooms/" + club.id() + "/join")
                        .header("Authorization", "Bearer " + carol))
                .andExpect(status().isForbidden());
    }

    @Test
    void rolesAndBans() throws Exception {
        stubMail();
        String alice = registerAndToken("rolealice", "rolealice@example.com");
        String bob = registerAndToken("rolebob", "rolebob@example.com");
        String carol = registerAndToken("rolecarol", "rolecarol@example.com");
        UUID aliceId = currentUserId(alice);
        UUID bobId = currentUserId(bob);
        UUID carolId = currentUserId(carol);

        RoomResponse room = createRoom(alice, "roles" + suffix(), null, RoomVisibility.PUBLIC);

        // bob joins as member
        mvc.perform(post("/rooms/" + room.id() + "/join")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());
        mvc.perform(post("/rooms/" + room.id() + "/join")
                        .header("Authorization", "Bearer " + carol))
                .andExpect(status().isOk());

        // alice (owner) promotes bob to ADMIN
        mvc.perform(put("/rooms/" + room.id() + "/members/" + bobId + "/role")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new RoleUpdateRequest(ParticipantRole.ADMIN))))
                .andExpect(status().isNoContent());

        // bob (admin) cannot demote the owner
        mvc.perform(put("/rooms/" + room.id() + "/members/" + aliceId + "/role")
                        .header("Authorization", "Bearer " + bob)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new RoleUpdateRequest(ParticipantRole.MEMBER))))
                .andExpect(status().isForbidden());

        // bob (admin) cannot promote carol to admin (only owner can promote members)
        mvc.perform(put("/rooms/" + room.id() + "/members/" + carolId + "/role")
                        .header("Authorization", "Bearer " + bob)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new RoleUpdateRequest(ParticipantRole.ADMIN))))
                .andExpect(status().isForbidden());

        // bob (admin) bans carol — atomic: removes participant + creates ban
        mvc.perform(delete("/rooms/" + room.id() + "/members/" + carolId)
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isNoContent());

        // carol cannot rejoin
        mvc.perform(post("/rooms/" + room.id() + "/join")
                        .header("Authorization", "Bearer " + carol))
                .andExpect(status().isForbidden());

        // ban list shows carol, banned by bob
        MvcResult bansR = mvc.perform(get("/rooms/" + room.id() + "/bans")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk()).andReturn();
        List<BanResponse> bans = json.readValue(
                bansR.getResponse().getContentAsString(),
                json.getTypeFactory().constructCollectionType(List.class, BanResponse.class));
        assertThat(bans).hasSize(1);
        assertThat(bans.get(0).userId()).isEqualTo(carolId);
        assertThat(bans.get(0).bannedBy()).isEqualTo(bobId);

        // alice (owner) unbans carol → carol rejoins
        mvc.perform(delete("/rooms/" + room.id() + "/bans/" + carolId)
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isNoContent());
        mvc.perform(post("/rooms/" + room.id() + "/join")
                        .header("Authorization", "Bearer " + carol))
                .andExpect(status().isOk());

        // owner cannot be banned
        mvc.perform(delete("/rooms/" + room.id() + "/members/" + aliceId)
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isForbidden());

        // alice (owner) demotes bob back to MEMBER
        mvc.perform(put("/rooms/" + room.id() + "/members/" + bobId + "/role")
                        .header("Authorization", "Bearer " + alice)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new RoleUpdateRequest(ParticipantRole.MEMBER))))
                .andExpect(status().isNoContent());

        // non-admin bob no longer sees bans
        mvc.perform(get("/rooms/" + room.id() + "/bans")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isForbidden());
    }

    @Test
    void deletionCascades() throws Exception {
        stubMail();
        String alice = registerAndToken("delalice", "delalice@example.com");
        String bob = registerAndToken("delbob", "delbob@example.com");

        RoomResponse room = createRoom(alice, "doomed" + suffix(), null, RoomVisibility.PUBLIC);
        mvc.perform(post("/rooms/" + room.id() + "/join")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk());

        // non-owner cannot delete
        mvc.perform(delete("/rooms/" + room.id())
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isForbidden());

        // alice deletes
        mvc.perform(delete("/rooms/" + room.id())
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isNoContent());

        // room gone
        mvc.perform(get("/rooms/" + room.id())
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isNotFound());

        // bob's /users/me/rooms no longer includes it
        MvcResult mine = mvc.perform(get("/users/me/rooms")
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk()).andReturn();
        List<RoomResponse> bobRooms = json.readValue(
                mine.getResponse().getContentAsString(),
                json.getTypeFactory().constructCollectionType(List.class, RoomResponse.class));
        assertThat(bobRooms).extracting(RoomResponse::id).doesNotContain(room.id());
    }

    // -------- helpers --------

    private String registerAndToken(String username, String email) throws Exception {
        MvcResult r = mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new RegisterRequest(email, username, "supersecret123"))))
                .andExpect(status().isOk())
                .andReturn();
        return json.readValue(r.getResponse().getContentAsString(), AuthResponse.class).accessToken();
    }

    private UUID currentUserId(String token) throws Exception {
        // Parse from sessions list (simpler than decoding JWT). Any session row has the user_id we want.
        MvcResult r = mvc.perform(get("/auth/sessions").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn();
        // Session list doesn't include userId directly; decode JWT sub claim instead.
        String payload = token.split("\\.")[1];
        byte[] decoded = java.util.Base64.getUrlDecoder().decode(payload);
        String jsonStr = new String(decoded);
        com.fasterxml.jackson.databind.JsonNode node = json.readTree(jsonStr);
        return UUID.fromString(node.get("sub").asText());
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

    private ResultActions perform(String token, org.springframework.test.web.servlet.RequestBuilder rb) throws Exception {
        return mvc.perform(rb);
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
