package com.chatify.attachment;

import com.chatify.attachment.dto.AttachmentResponse;
import com.chatify.attachment.entity.Attachment;
import com.chatify.attachment.repository.AttachmentRepository;
import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.conversation.repository.ConversationParticipantRepository;
import com.chatify.message.entity.Message;
import com.chatify.message.repository.MessageRepository;
import org.apache.tika.Tika;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AttachmentServiceTest {

    @Mock AttachmentRepository attachmentRepository;
    @Mock MessageRepository messageRepository;
    @Mock ConversationParticipantRepository participantRepository;

    @TempDir Path tempStorage;

    private AttachmentService service;
    private AttachmentProperties props;

    @BeforeEach
    void setUp() {
        props = new AttachmentProperties(tempStorage, 3L * 1024 * 1024, 20L * 1024 * 1024);
        service = new AttachmentService(attachmentRepository, messageRepository,
                participantRepository, new Tika(), props);
    }

    // -------- storeForMessage --------

    @Test
    void storeWritesFileToBucketAndReturnsUnsavedAttachment() throws IOException {
        byte[] bytes = "hello world".getBytes();
        MockMultipartFile file = new MockMultipartFile("file", "note.txt", "text/plain", bytes);
        UUID messageId = UUID.randomUUID();

        Attachment att = service.storeForMessage(file, messageId, " nice comment ");

        assertThat(att.getMessageId()).isEqualTo(messageId);
        assertThat(att.getOriginalFilename()).isEqualTo("note.txt");
        assertThat(att.getSizeBytes()).isEqualTo(bytes.length);
        assertThat(att.getMimeType()).isEqualTo("text/plain");
        assertThat(att.isImage()).isFalse();
        assertThat(att.getComment()).isEqualTo("nice comment");
        Path stored = Path.of(att.getStoredPath());
        assertThat(Files.exists(stored)).isTrue();
        assertThat(Files.readAllBytes(stored)).isEqualTo(bytes);
        // bucketed: {yyyy}/{MM}/{uuid[:2]}/{uuid}
        assertThat(stored.getParent().getFileName().toString())
                .isEqualTo(att.getId().toString().substring(0, 2));
    }

    @Test
    void storeEmptyFileRejected() {
        MockMultipartFile empty = new MockMultipartFile("file", "x.txt", "text/plain", new byte[0]);
        assertThatThrownBy(() -> service.storeForMessage(empty, UUID.randomUUID(), null))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("EMPTY_FILE"));
    }

    @Test
    void storeOverMaxFileRejected() {
        // Build a mock file whose size() returns above max but skip real byte array to keep test cheap.
        MockMultipartFile fake = new MockMultipartFile("file", "big.bin",
                "application/octet-stream", "x".getBytes()) {
            @Override public long getSize() { return props.maxFileBytes() + 1; }
        };
        assertThatThrownBy(() -> service.storeForMessage(fake, UUID.randomUUID(), null))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("FILE_TOO_LARGE"));
    }

    @Test
    void storeImageOverImageMaxRejected() {
        // Tiny PNG magic-number so Tika detects image/png, but we lie about the size.
        byte[] pngHeader = new byte[]{
                (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n',
                0, 0, 0, 13, 'I', 'H', 'D', 'R',
                0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0, (byte) 0x90, 'w', 'S', (byte) 0xde
        };
        MockMultipartFile img = new MockMultipartFile("file", "x.png", "image/png", pngHeader) {
            @Override public long getSize() { return props.maxImageBytes() + 1; }
        };
        assertThatThrownBy(() -> service.storeForMessage(img, UUID.randomUUID(), null))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("IMAGE_TOO_LARGE"));
    }

    @Test
    void storeDetectsImageViaContentNotClientContentType() throws IOException {
        byte[] pngHeader = new byte[]{
                (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n',
                0, 0, 0, 13, 'I', 'H', 'D', 'R',
                0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0, (byte) 0x90, 'w', 'S', (byte) 0xde
        };
        // Claims text/plain but bytes say PNG. Server must detect image/png.
        MockMultipartFile img = new MockMultipartFile("file", "pic.png", "text/plain", pngHeader);

        Attachment att = service.storeForMessage(img, UUID.randomUUID(), null);

        assertThat(att.isImage()).isTrue();
        assertThat(att.getMimeType()).startsWith("image/");
    }

    @Test
    void storeFallsBackToClientContentTypeOnTikaIOException() throws IOException {
        Tika throwingTika = mock(Tika.class);
        AttachmentService svc = new AttachmentService(
                attachmentRepository, messageRepository, participantRepository, throwingTika, props);
        when(throwingTika.detect(any(java.io.InputStream.class)))
                .thenThrow(new IOException("boom"));
        MockMultipartFile file = new MockMultipartFile("file", "a.txt",
                "application/custom", "data".getBytes());

        Attachment att = svc.storeForMessage(file, UUID.randomUUID(), null);

        assertThat(att.getMimeType()).isEqualTo("application/custom");
    }

    @Test
    void storeBlankCommentNormalizesToNull() {
        MockMultipartFile file = new MockMultipartFile("file", "a.txt",
                "text/plain", "data".getBytes());
        Attachment att = service.storeForMessage(file, UUID.randomUUID(), "   ");
        assertThat(att.getComment()).isNull();
    }

    // -------- download --------

    @Test
    void downloadSuccessStreamsFileWithOriginalFilenameHeader() throws IOException {
        UUID aId = UUID.randomUUID();
        UUID msgId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        Path stored = tempStorage.resolve("blob.bin");
        Files.writeString(stored, "hello");

        Attachment att = Attachment.builder()
                .id(aId)
                .messageId(msgId)
                .originalFilename("grüße.txt")
                .storedPath(stored.toString())
                .mimeType("text/plain")
                .sizeBytes(5L)
                .image(false)
                .uploadedAt(Instant.now())
                .build();

        AppUserPrincipal me = new AppUserPrincipal(UUID.randomUUID(), "alice");
        when(attachmentRepository.findById(aId)).thenReturn(Optional.of(att));
        Message msg = Message.builder().id(msgId).conversationId(convId).build();
        when(messageRepository.findById(msgId)).thenReturn(Optional.of(msg));
        when(participantRepository.existsMembership(convId, me.id())).thenReturn(true);

        ResponseEntity<FileSystemResource> resp = service.download(me, aId);

        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(resp.getHeaders().getContentLength()).isEqualTo(5L);
        String dispo = resp.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION);
        assertThat(dispo).isNotNull();
        assertThat(dispo).startsWith("attachment; filename*=UTF-8''");
        assertThat(resp.getHeaders().getContentType()).isEqualTo(MediaType.parseMediaType("text/plain"));
    }

    @Test
    void downloadAttachmentNotFound() {
        UUID aId = UUID.randomUUID();
        when(attachmentRepository.findById(aId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.download(
                new AppUserPrincipal(UUID.randomUUID(), "u"), aId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("ATTACHMENT_NOT_FOUND"));
    }

    @Test
    void downloadMissingUnderlyingMessageRow() {
        UUID aId = UUID.randomUUID();
        UUID msgId = UUID.randomUUID();
        Attachment att = Attachment.builder().id(aId).messageId(msgId)
                .storedPath("/nope").originalFilename("x").mimeType("text/plain")
                .sizeBytes(1L).image(false).uploadedAt(Instant.now()).build();
        when(attachmentRepository.findById(aId)).thenReturn(Optional.of(att));
        when(messageRepository.findById(msgId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.download(
                new AppUserPrincipal(UUID.randomUUID(), "u"), aId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("ATTACHMENT_NOT_FOUND"));
    }

    @Test
    void downloadNonMemberRejected() {
        UUID aId = UUID.randomUUID();
        UUID msgId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        AppUserPrincipal me = new AppUserPrincipal(UUID.randomUUID(), "alice");
        Attachment att = Attachment.builder().id(aId).messageId(msgId)
                .storedPath("/anything").originalFilename("x").mimeType("text/plain")
                .sizeBytes(1L).image(false).uploadedAt(Instant.now()).build();
        when(attachmentRepository.findById(aId)).thenReturn(Optional.of(att));
        when(messageRepository.findById(msgId))
                .thenReturn(Optional.of(Message.builder().id(msgId).conversationId(convId).build()));
        when(participantRepository.existsMembership(convId, me.id())).thenReturn(false);

        assertThatThrownBy(() -> service.download(me, aId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_MEMBER"));
    }

    @Test
    void downloadMissingFileOnDiskReturns404() {
        UUID aId = UUID.randomUUID();
        UUID msgId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        AppUserPrincipal me = new AppUserPrincipal(UUID.randomUUID(), "alice");
        Attachment att = Attachment.builder().id(aId).messageId(msgId)
                .storedPath(tempStorage.resolve("does-not-exist").toString())
                .originalFilename("x").mimeType("text/plain")
                .sizeBytes(1L).image(false).uploadedAt(Instant.now()).build();
        when(attachmentRepository.findById(aId)).thenReturn(Optional.of(att));
        when(messageRepository.findById(msgId))
                .thenReturn(Optional.of(Message.builder().id(msgId).conversationId(convId).build()));
        when(participantRepository.existsMembership(convId, me.id())).thenReturn(true);

        assertThatThrownBy(() -> service.download(me, aId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("FILE_MISSING"));
    }

    @Test
    void downloadMalformedMimeFallsBackToOctetStream() throws IOException {
        UUID aId = UUID.randomUUID();
        UUID msgId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        Path stored = tempStorage.resolve("b.bin");
        Files.writeString(stored, "x");
        AppUserPrincipal me = new AppUserPrincipal(UUID.randomUUID(), "alice");
        Attachment att = Attachment.builder().id(aId).messageId(msgId)
                .storedPath(stored.toString())
                .originalFilename("b.bin").mimeType("not a real mime")
                .sizeBytes(1L).image(false).uploadedAt(Instant.now()).build();
        when(attachmentRepository.findById(aId)).thenReturn(Optional.of(att));
        when(messageRepository.findById(msgId))
                .thenReturn(Optional.of(Message.builder().id(msgId).conversationId(convId).build()));
        when(participantRepository.existsMembership(convId, me.id())).thenReturn(true);

        ResponseEntity<FileSystemResource> resp = service.download(me, aId);

        assertThat(resp.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_OCTET_STREAM);
    }

    // -------- enrichment helpers --------

    @Test
    void toResponsesByMessageIdEmptyIsEmpty() {
        assertThat(service.toResponsesByMessageId(List.of())).isEmpty();
    }

    @Test
    void toResponsesByMessageIdGroupsByMessageId() {
        UUID m1 = UUID.randomUUID();
        UUID m2 = UUID.randomUUID();
        Attachment a1 = Attachment.builder().id(UUID.randomUUID()).messageId(m1)
                .originalFilename("a").storedPath("/p/a").mimeType("text/plain")
                .sizeBytes(1L).image(false).uploadedAt(Instant.now()).build();
        Attachment a2 = Attachment.builder().id(UUID.randomUUID()).messageId(m1)
                .originalFilename("b").storedPath("/p/b").mimeType("text/plain")
                .sizeBytes(1L).image(false).uploadedAt(Instant.now()).build();
        Attachment a3 = Attachment.builder().id(UUID.randomUUID()).messageId(m2)
                .originalFilename("c").storedPath("/p/c").mimeType("image/png")
                .sizeBytes(1L).image(true).uploadedAt(Instant.now()).build();
        Collection<UUID> ids = Set.of(m1, m2);
        when(attachmentRepository.findByMessageIdIn(ids)).thenReturn(List.of(a1, a2, a3));

        Map<UUID, List<AttachmentResponse>> out = service.toResponsesByMessageId(ids);

        assertThat(out.get(m1)).hasSize(2);
        assertThat(out.get(m2)).hasSize(1);
        assertThat(out.get(m2).get(0).downloadUrl()).startsWith("/attachments/");
    }

    @Test
    void toResponsesByMessageIdSingle() {
        UUID m = UUID.randomUUID();
        Attachment a = Attachment.builder().id(UUID.randomUUID()).messageId(m)
                .originalFilename("a").storedPath("/p").mimeType("text/plain")
                .sizeBytes(1L).image(false).uploadedAt(Instant.now()).build();
        when(attachmentRepository.findByMessageId(m)).thenReturn(List.of(a));

        List<AttachmentResponse> out = service.toResponses(m);
        assertThat(out).hasSize(1);
        assertThat(out.get(0).originalFilename()).isEqualTo("a");
    }

    // -------- static helpers (sanitizeFilename, disposition) --------
    // via reflection-lite: these are package-private static

    @Test
    void sanitizeFilenameStripsNullAndPathComponents() {
        assertThat(AttachmentService.sanitizeFilename("a/b\\c.txt")).isEqualTo("c.txt");
        assertThat(AttachmentService.sanitizeFilename("evil\0file.txt")).isEqualTo("evilfile.txt");
        assertThat(AttachmentService.sanitizeFilename(null)).isEqualTo("file");
        assertThat(AttachmentService.sanitizeFilename("   ")).isEqualTo("file");
        assertThat(AttachmentService.sanitizeFilename("")).isEqualTo("file");
    }

    @Test
    void sanitizeFilenameTruncatesTo255() {
        String long1 = "x".repeat(260);
        String sanitized = AttachmentService.sanitizeFilename(long1);
        assertThat(sanitized).hasSize(255);
    }

    @Test
    void sanitizeFilenameEmptyAfterStripPathComponents() {
        // Name that's only path separators collapses down to empty → "file"
        assertThat(AttachmentService.sanitizeFilename("/")).isEqualTo("file");
    }

    @Test
    void dispositionInlineForImageAndPdf() {
        assertThat(AttachmentService.disposition("a.png", "image/png"))
                .startsWith("inline; filename*=UTF-8''");
        assertThat(AttachmentService.disposition("a.pdf", "application/pdf"))
                .startsWith("inline; filename*=UTF-8''");
    }

    @Test
    void dispositionAttachmentForOtherMimes() {
        assertThat(AttachmentService.disposition("a.txt", "text/plain"))
                .startsWith("attachment; filename*=UTF-8''");
        assertThat(AttachmentService.disposition("a.zip", null))
                .startsWith("attachment; filename*=UTF-8''");
    }

    @Test
    void dispositionEncodesSpacesAsPercent20() {
        String out = AttachmentService.disposition("hello world.txt", "text/plain");
        assertThat(out).contains("hello%20world.txt");
    }

    @Test
    void resolveStoragePathUsesDateAndUuidPrefix() {
        UUID id = UUID.fromString("abcdef01-2345-6789-abcd-ef0123456789");
        Instant at = Instant.parse("2026-04-22T10:15:30Z");
        Path p = service.resolveStoragePath(id, at);
        assertThat(p.toString().replace('\\', '/'))
                .endsWith("/2026/04/ab/" + id);
    }
}
