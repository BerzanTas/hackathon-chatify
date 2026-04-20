package com.chatify.attachment;

import com.chatify.auth.dto.AuthResponse;
import com.chatify.auth.dto.RegisterRequest;
import com.chatify.message.dto.MessageResponse;
import com.chatify.room.RoomVisibility;
import com.chatify.room.dto.CreateRoomRequest;
import com.chatify.room.dto.RoomResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import com.chatify.attachment.repository.AttachmentRepository;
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
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class AttachmentsIT {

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
        // override the multipart temp dir too so Spring can actually create it
        registry.add("spring.servlet.multipart.location", () -> tempStorageRoot.resolve("tmp").toString());
    }

    @MockBean JavaMailSender mailSender;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AttachmentRepository attachmentRepository;

    @Test
    void uploadAndDownloadRoundTrip() throws Exception {
        stubMail();
        String alice = token("attAlice", "attalice@a.l");
        String bob = token("attBob", "attbob@a.l");
        RoomResponse room = createRoom(alice, "att1" + suffix(), RoomVisibility.PUBLIC);
        join(bob, room.id());

        byte[] payload = "hello attachment world\n".getBytes();
        MockMultipartFile file = new MockMultipartFile("file", "greeting.txt", "text/plain", payload);

        MvcResult up = mvc.perform(multipart("/conversations/" + room.id() + "/messages")
                        .file(file)
                        .param("content", "here is a file")
                        .param("comment", "notes")
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isCreated())
                .andReturn();
        MessageResponse msg = json.readValue(up.getResponse().getContentAsString(), MessageResponse.class);
        assertThat(msg.content()).isEqualTo("here is a file");
        assertThat(msg.attachments()).hasSize(1);
        assertThat(msg.attachments().get(0).originalFilename()).isEqualTo("greeting.txt");
        assertThat(msg.attachments().get(0).sizeBytes()).isEqualTo(payload.length);
        assertThat(msg.attachments().get(0).image()).isFalse();

        UUID attachmentId = msg.attachments().get(0).id();

        // Bob (member) downloads — bytes match, Content-Disposition carries the name
        MvcResult dl = mvc.perform(get("/attachments/" + attachmentId)
                        .header("Authorization", "Bearer " + bob))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("greeting.txt")))
                .andExpect(content().bytes(payload))
                .andReturn();
        assertThat(dl.getResponse().getContentType()).startsWith("text/plain");
    }

    @Test
    void attachmentOnlyMessageAllowed() throws Exception {
        stubMail();
        String alice = token("attOnlyAlice", "attonlyalice@a.l");
        RoomResponse room = createRoom(alice, "attonly" + suffix(), RoomVisibility.PUBLIC);

        MockMultipartFile file = new MockMultipartFile("file", "cat.png", "image/png", fakePng(4096));
        MvcResult up = mvc.perform(multipart("/conversations/" + room.id() + "/messages")
                        .file(file)
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isCreated())
                .andReturn();
        MessageResponse msg = json.readValue(up.getResponse().getContentAsString(), MessageResponse.class);
        assertThat(msg.content()).isEqualTo("");
        assertThat(msg.attachments()).hasSize(1);
        assertThat(msg.attachments().get(0).image()).isTrue();
    }

    @Test
    void imageOver3MbRejected() throws Exception {
        stubMail();
        String alice = token("imgAlice", "imgalice@a.l");
        RoomResponse room = createRoom(alice, "imgcap" + suffix(), RoomVisibility.PUBLIC);

        byte[] big = fakePng(4 * 1024 * 1024); // 4 MB image
        MockMultipartFile file = new MockMultipartFile("file", "big.png", "image/png", big);

        mvc.perform(multipart("/conversations/" + room.id() + "/messages")
                        .file(file)
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isBadRequest());
    }

    @Test
    void nonMemberCannotDownload() throws Exception {
        stubMail();
        String alice = token("permAlice", "permalice@a.l");
        String carol = token("permCarol", "permcarol@a.l");
        RoomResponse room = createRoom(alice, "perm" + suffix(), RoomVisibility.PUBLIC);

        MockMultipartFile file = new MockMultipartFile("file", "secret.txt", "text/plain",
                "members only".getBytes());
        MvcResult up = mvc.perform(multipart("/conversations/" + room.id() + "/messages")
                        .file(file)
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isCreated()).andReturn();
        MessageResponse msg = json.readValue(up.getResponse().getContentAsString(), MessageResponse.class);
        UUID attachmentId = msg.attachments().get(0).id();

        // carol never joined → 403
        mvc.perform(get("/attachments/" + attachmentId)
                        .header("Authorization", "Bearer " + carol))
                .andExpect(status().isForbidden());
    }

    @Test
    void deletingRoomUnlinksFiles() throws Exception {
        stubMail();
        String alice = token("delAlice", "delalice@a.l");
        RoomResponse room = createRoom(alice, "delfs" + suffix(), RoomVisibility.PUBLIC);

        MockMultipartFile file = new MockMultipartFile("file", "gone.txt", "text/plain",
                "will be purged".getBytes());
        MvcResult up = mvc.perform(multipart("/conversations/" + room.id() + "/messages")
                        .file(file)
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isCreated()).andReturn();
        MessageResponse msg = json.readValue(up.getResponse().getContentAsString(), MessageResponse.class);
        UUID attachmentId = msg.attachments().get(0).id();

        // Read the canonical stored path from the DB row itself — no disk scan needed.
        Path onDisk = Path.of(attachmentRepository.findById(attachmentId).orElseThrow().getStoredPath());
        assertThat(Files.exists(onDisk))
                .as("attachment file should exist on disk at %s", onDisk)
                .isTrue();

        // delete room
        mvc.perform(delete("/rooms/" + room.id())
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isNoContent());

        // attachment row gone → 404 on download
        mvc.perform(get("/attachments/" + attachmentId)
                        .header("Authorization", "Bearer " + alice))
                .andExpect(status().isNotFound());

        // Give the AFTER_COMMIT listener a moment and assert the file is gone
        for (int i = 0; i < 20 && Files.exists(onDisk); i++) {
            Thread.sleep(50);
        }
        assertThat(Files.exists(onDisk))
                .as("attachment file should be unlinked after room delete")
                .isFalse();
    }

    // -------- helpers --------

    private Path findFileOnDisk(UUID attachmentId) throws Exception {
        try (java.util.stream.Stream<Path> walk = Files.walk(tempStorageRoot)) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().equals(attachmentId.toString()))
                    .findFirst()
                    .orElse(null);
        }
    }

    private String token(String username, String email) throws Exception {
        MvcResult r = mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new RegisterRequest(email, username, "supersecret123"))))
                .andExpect(status().isOk())
                .andReturn();
        return json.readValue(r.getResponse().getContentAsString(), AuthResponse.class).accessToken();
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

    private static byte[] fakePng(int size) {
        // PNG magic header (8 bytes) + zero-filled body. Tika recognizes by magic bytes.
        byte[] out = new byte[size];
        out[0] = (byte) 0x89; out[1] = 0x50; out[2] = 0x4E; out[3] = 0x47;
        out[4] = 0x0D; out[5] = 0x0A; out[6] = 0x1A; out[7] = 0x0A;
        return out;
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
