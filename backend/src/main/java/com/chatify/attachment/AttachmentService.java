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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AttachmentService {

    private static final Logger log = LoggerFactory.getLogger(AttachmentService.class);
    private static final DateTimeFormatter YEAR_FMT = DateTimeFormatter.ofPattern("yyyy").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("MM").withZone(ZoneOffset.UTC);
    private static final String FALLBACK_MIME = "application/octet-stream";

    private final AttachmentRepository attachmentRepository;
    private final MessageRepository messageRepository;
    private final ConversationParticipantRepository participantRepository;
    private final Tika tika;
    private final AttachmentProperties props;

    public AttachmentService(AttachmentRepository attachmentRepository,
                             MessageRepository messageRepository,
                             ConversationParticipantRepository participantRepository,
                             Tika tika,
                             AttachmentProperties props) {
        this.attachmentRepository = attachmentRepository;
        this.messageRepository = messageRepository;
        this.participantRepository = participantRepository;
        this.tika = tika;
        this.props = props;
    }

    // -------- upload --------

    /**
     * Detects MIME, enforces the 3 MB image / 20 MB file ceilings, writes the
     * file to {@code /data/files/{yyyy}/{MM}/{uuid[:2]}/{uuid}}, and returns an
     * unsaved Attachment row bound to the given message. The caller persists.
     */
    public Attachment storeForMessage(MultipartFile file, UUID messageId, String comment) {
        long size = file.getSize();
        if (size <= 0) {
            throw AppException.badRequest("EMPTY_FILE", "Uploaded file is empty");
        }
        if (size > props.maxFileBytes()) {
            throw AppException.badRequest("FILE_TOO_LARGE",
                    "File exceeds the " + humanMegabytes(props.maxFileBytes()) + " ceiling");
        }

        String mime = detectMime(file);
        boolean isImage = mime.startsWith("image/");
        if (isImage && size > props.maxImageBytes()) {
            throw AppException.badRequest("IMAGE_TOO_LARGE",
                    "Image exceeds the " + humanMegabytes(props.maxImageBytes()) + " ceiling");
        }

        UUID attachmentId = UUID.randomUUID();
        Path target = resolveStoragePath(attachmentId, Instant.now());
        try {
            Files.createDirectories(target.getParent());
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            log.error("Failed to write attachment {}", attachmentId, ex);
            throw new AppException(org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR,
                    "STORAGE_FAILED", "Failed to write uploaded file");
        }

        String originalFilename = sanitizeFilename(file.getOriginalFilename());

        return Attachment.builder()
                .id(attachmentId)
                .messageId(messageId)
                .originalFilename(originalFilename)
                .storedPath(target.toString())
                .mimeType(mime)
                .sizeBytes(size)
                .image(isImage)
                .comment((comment == null || comment.isBlank()) ? null : comment.trim())
                .uploadedAt(Instant.now())
                .build();
    }

    // -------- download --------

    @Transactional(readOnly = true)
    public ResponseEntity<FileSystemResource> download(AppUserPrincipal me, UUID attachmentId) {
        Attachment attachment = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> AppException.notFound("ATTACHMENT_NOT_FOUND", "Attachment not found"));

        Message message = messageRepository.findById(attachment.getMessageId())
                .orElseThrow(() -> AppException.notFound("ATTACHMENT_NOT_FOUND", "Attachment not found"));

        if (!participantRepository.existsMembership(message.getConversationId(), me.id())) {
            throw AppException.forbidden("NOT_MEMBER", "Not a member of this conversation");
        }

        Path file = Path.of(attachment.getStoredPath());
        if (!Files.exists(file)) {
            log.error("Attachment row {} points to missing file {}", attachmentId, attachment.getStoredPath());
            throw AppException.notFound("FILE_MISSING", "Underlying file missing");
        }

        MediaType contentType;
        try {
            contentType = MediaType.parseMediaType(attachment.getMimeType());
        } catch (Exception ex) {
            contentType = MediaType.APPLICATION_OCTET_STREAM;
        }

        return ResponseEntity.ok()
                .contentType(contentType)
                .contentLength(attachment.getSizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        disposition(attachment.getOriginalFilename(), attachment.getMimeType()))
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=0, must-revalidate")
                .body(new FileSystemResource(file));
    }

    // -------- enrichment helpers --------

    public List<AttachmentResponse> toResponses(UUID messageId) {
        return attachmentRepository.findByMessageId(messageId).stream()
                .map(this::toResponse)
                .toList();
    }

    public Map<UUID, List<AttachmentResponse>> toResponsesByMessageId(Collection<UUID> messageIds) {
        if (messageIds.isEmpty()) return Collections.emptyMap();
        List<Attachment> all = attachmentRepository.findByMessageIdIn(messageIds);
        return all.stream()
                .map(this::toResponsePair)
                .collect(Collectors.groupingBy(Pair::messageId,
                        Collectors.mapping(Pair::response, Collectors.toList())));
    }

    private record Pair(UUID messageId, AttachmentResponse response) {}

    private Pair toResponsePair(Attachment a) {
        return new Pair(a.getMessageId(), toResponse(a));
    }

    private AttachmentResponse toResponse(Attachment a) {
        return new AttachmentResponse(
                a.getId(),
                a.getOriginalFilename(),
                a.getMimeType(),
                a.getSizeBytes(),
                a.isImage(),
                a.getComment(),
                a.getUploadedAt(),
                "/attachments/" + a.getId()
        );
    }

    // -------- path / MIME helpers --------

    Path resolveStoragePath(UUID attachmentId, Instant uploadedAt) {
        String year = YEAR_FMT.format(uploadedAt);
        String month = MONTH_FMT.format(uploadedAt);
        String prefix = attachmentId.toString().substring(0, 2);
        return props.storagePath().resolve(year).resolve(month).resolve(prefix).resolve(attachmentId.toString());
    }

    private String detectMime(MultipartFile file) {
        try (InputStream in = new BufferedInputStream(file.getInputStream())) {
            String detected = tika.detect(in);
            if (detected == null || detected.isBlank()) return fallbackFromFile(file);
            return detected;
        } catch (IOException ex) {
            log.warn("Tika detection failed for {}, falling back", file.getOriginalFilename(), ex);
            return fallbackFromFile(file);
        }
    }

    private String fallbackFromFile(MultipartFile file) {
        String ct = file.getContentType();
        return (ct == null || ct.isBlank()) ? FALLBACK_MIME : ct;
    }

    static String sanitizeFilename(String name) {
        if (name == null || name.isBlank()) return "file";
        String trimmed = name.replace("\u0000", "").trim();
        int slash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        if (slash >= 0) trimmed = trimmed.substring(slash + 1);
        if (trimmed.isEmpty()) return "file";
        if (trimmed.length() > 255) trimmed = trimmed.substring(trimmed.length() - 255);
        return trimmed;
    }

    static String disposition(String originalFilename, String mimeType) {
        String encoded = URLEncoder.encode(originalFilename, StandardCharsets.UTF_8)
                .replace("+", "%20");
        String mode = isBrowserViewable(mimeType) ? "inline" : "attachment";
        return mode + "; filename*=UTF-8''" + encoded;
    }

    private static boolean isBrowserViewable(String mimeType) {
        if (mimeType == null) return false;
        String m = mimeType.toLowerCase();
        return m.startsWith("image/") || m.equals("application/pdf");
    }

    private static String humanMegabytes(long bytes) {
        return (bytes / (1024 * 1024)) + " MB";
    }

    // exposed for scheduled cleanup hooks in later milestones
    public AttachmentProperties properties() { return props; }
}
