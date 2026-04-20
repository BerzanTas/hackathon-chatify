package com.chatify.jobs;

import com.chatify.attachment.AttachmentProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class OrphanSweeperIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:3.13-management-alpine");

    @TempDir static Path storageRoot;

    @TestConfiguration
    static class TestStorage {
        @Bean
        @Primary
        AttachmentProperties attachmentProperties() {
            return new AttachmentProperties(storageRoot, 3L * 1024 * 1024, 20L * 1024 * 1024);
        }
    }

    @Autowired OrphanFileSweeper sweeper;
    @Autowired JdbcTemplate jdbc;

    @Test
    void sweeperEnqueuesOnlyOrphansAndConsumerDeletesThem() throws IOException {
        Instant now = Instant.now();

        UUID convId = UUID.randomUUID();
        UUID msgId = UUID.randomUUID();
        jdbc.update("INSERT INTO conversations(id, type, created_at) VALUES (?, 'ROOM', ?)",
                convId, Timestamp.from(now));
        jdbc.update("INSERT INTO messages(id, conversation_id, sender_id, content, created_at)"
                        + " VALUES (?, ?, NULL, 'anchor', ?)",
                msgId, convId, Timestamp.from(now));

        Path knownFile = writeBlob(UUID.randomUUID(), now, "known");
        UUID knownId = UUID.fromString(knownFile.getFileName().toString());
        jdbc.update("INSERT INTO attachments(id, message_id, original_filename, stored_path, mime_type,"
                        + " size_bytes, is_image, uploaded_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                knownId, msgId, "known.bin", knownFile.toString(),
                "application/octet-stream", Files.size(knownFile), false, Timestamp.from(now));

        Path orphanA = writeBlob(UUID.randomUUID(), now, "orphan-a");
        Path orphanB = writeBlob(UUID.randomUUID(), now, "orphan-b");

        int enqueued = sweeper.sweep();
        assertThat(enqueued).isEqualTo(2);

        // Consumer on files.cleanup is a live @RabbitListener; give it a moment
        // to unlink the blobs we just published.
        await().atMost(java.time.Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(Files.exists(orphanA)).isFalse();
            assertThat(Files.exists(orphanB)).isFalse();
            assertThat(Files.exists(knownFile)).isTrue();
        });
    }

    private Path writeBlob(UUID id, Instant when, String content) throws IOException {
        String year = DateTimeFormatter.ofPattern("yyyy").withZone(ZoneOffset.UTC).format(when);
        String month = DateTimeFormatter.ofPattern("MM").withZone(ZoneOffset.UTC).format(when);
        Path dir = storageRoot.resolve(year).resolve(month).resolve(id.toString().substring(0, 2));
        Files.createDirectories(dir);
        Path file = dir.resolve(id.toString());
        Files.writeString(file, content);
        return file;
    }
}
