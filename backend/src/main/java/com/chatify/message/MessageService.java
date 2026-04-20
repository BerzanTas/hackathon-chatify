package com.chatify.message;

import com.chatify.attachment.AttachmentService;
import com.chatify.attachment.dto.AttachmentResponse;
import com.chatify.attachment.entity.Attachment;
import com.chatify.attachment.repository.AttachmentRepository;
import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.conversation.ConversationType;
import com.chatify.conversation.ParticipantRole;
import com.chatify.conversation.entity.Conversation;
import com.chatify.conversation.entity.ConversationParticipant;
import com.chatify.conversation.repository.ConversationParticipantRepository;
import com.chatify.conversation.repository.ConversationRepository;
import com.chatify.friendship.FriendshipService;
import com.chatify.message.dto.EditMessageRequest;
import com.chatify.message.dto.MarkReadResponse;
import com.chatify.message.dto.MessageResponse;
import com.chatify.message.dto.SendMessageRequest;
import com.chatify.message.entity.Message;
import com.chatify.message.repository.MessageRepository;
import com.chatify.common.metrics.ChatifyMetrics;
import com.chatify.user.User;
import com.chatify.user.UserRepository;
import io.micrometer.core.instrument.Counter;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class MessageService {

    private static final int MAX_CONTENT_BYTES = 3072;
    private static final int DEFAULT_PAGE_SIZE = 50;
    private static final int MAX_PAGE_SIZE = 200;
    private static final int PREVIEW_CHARS = 140;

    private final MessageRepository messageRepository;
    private final ConversationRepository conversationRepository;
    private final ConversationParticipantRepository participantRepository;
    private final UserRepository userRepository;
    private final ApplicationEventPublisher events;
    private final AttachmentService attachmentService;
    private final AttachmentRepository attachmentRepository;
    private final FriendshipService friendshipService;
    private final Counter createdCounter;
    private final Counter editedCounter;
    private final Counter deletedCounter;

    public MessageService(MessageRepository messageRepository,
                          ConversationRepository conversationRepository,
                          ConversationParticipantRepository participantRepository,
                          UserRepository userRepository,
                          ApplicationEventPublisher events,
                          AttachmentService attachmentService,
                          AttachmentRepository attachmentRepository,
                          FriendshipService friendshipService,
                          ChatifyMetrics metrics) {
        this.messageRepository = messageRepository;
        this.conversationRepository = conversationRepository;
        this.participantRepository = participantRepository;
        this.userRepository = userRepository;
        this.events = events;
        this.attachmentService = attachmentService;
        this.attachmentRepository = attachmentRepository;
        this.friendshipService = friendshipService;
        this.createdCounter = metrics.messageCounter("created");
        this.editedCounter = metrics.messageCounter("edited");
        this.deletedCounter = metrics.messageCounter("deleted");
    }

    // -------- send / edit / delete --------

    @Transactional
    public MessageResponse sendMessage(AppUserPrincipal me, UUID conversationId, SendMessageRequest req) {
        return persistMessage(me, conversationId, req.content(), req.replyToId(), List.of(), null);
    }

    @Transactional
    public MessageResponse sendMessageWithAttachments(AppUserPrincipal me,
                                                      UUID conversationId,
                                                      String content,
                                                      UUID replyToId,
                                                      List<MultipartFile> files,
                                                      String comment) {
        if (files == null || files.isEmpty()) {
            throw AppException.badRequest("NO_FILES", "At least one file is required for multipart send");
        }
        return persistMessage(me, conversationId, content, replyToId, files, comment);
    }

    private MessageResponse persistMessage(AppUserPrincipal me,
                                           UUID conversationId,
                                           String content,
                                           UUID replyToId,
                                           List<MultipartFile> files,
                                           String comment) {
        boolean hasFiles = !files.isEmpty();
        String normalized = content == null ? "" : content;
        if (!hasFiles || !normalized.isBlank()) {
            validateContent(normalized);
        }
        Conversation conversation = conversationOrThrow(conversationId);
        ensureParticipant(conversationId, me.id());
        if (conversation.getType() == ConversationType.PERSONAL) {
            ensureDmSendAllowed(conversationId, me.id());
        }

        Message replyTarget = null;
        if (replyToId != null) {
            replyTarget = messageRepository.findById(replyToId)
                    .orElseThrow(() -> AppException.badRequest("REPLY_NOT_FOUND", "Reply target not found"));
            if (!replyTarget.getConversationId().equals(conversationId)) {
                throw AppException.badRequest("REPLY_CROSS_CONVERSATION",
                        "Cannot reply to a message from another conversation");
            }
        }

        Message msg = Message.builder()
                .conversationId(conversationId)
                .senderId(me.id())
                .content(normalized)
                .replyToId(replyTarget == null ? null : replyTarget.getId())
                .createdAt(Instant.now())
                .build();
        msg = messageRepository.save(msg);

        if (hasFiles) {
            for (MultipartFile file : files) {
                Attachment att = attachmentService.storeForMessage(file, msg.getId(), comment);
                attachmentRepository.save(att);
            }
        }

        events.publishEvent(new MessageSentEvent(conversationId, msg.getId(), MessageSentEvent.Kind.CREATED));
        createdCounter.increment();
        return enrich(List.of(msg)).get(0);
    }

    @Transactional
    public MessageResponse editMessage(AppUserPrincipal me, UUID messageId, EditMessageRequest req) {
        validateContent(req.content());
        Message msg = messageOrThrow(messageId);
        if (msg.getDeletedAt() != null) {
            throw AppException.badRequest("DELETED", "Cannot edit a deleted message");
        }
        if (msg.getSenderId() == null || !msg.getSenderId().equals(me.id())) {
            throw AppException.forbidden("NOT_AUTHOR", "Only the author can edit this message");
        }
        msg.setContent(req.content());
        msg.setEditedAt(Instant.now());
        messageRepository.save(msg);
        events.publishEvent(new MessageSentEvent(msg.getConversationId(), msg.getId(), MessageSentEvent.Kind.EDITED));
        editedCounter.increment();
        return enrich(List.of(msg)).get(0);
    }

    @Transactional
    public void deleteMessage(AppUserPrincipal me, UUID messageId) {
        Message msg = messageOrThrow(messageId);
        if (msg.getDeletedAt() != null) return; // idempotent

        boolean isAuthor = msg.getSenderId() != null && msg.getSenderId().equals(me.id());
        if (!isAuthor) {
            Conversation conv = conversationOrThrow(msg.getConversationId());
            if (conv.getType() != ConversationType.ROOM) {
                throw AppException.forbidden("NOT_AUTHOR", "Only the author can delete in a personal chat");
            }
            ConversationParticipant actor = participantRepository
                    .findByIdConversationIdAndIdUserId(msg.getConversationId(), me.id())
                    .orElseThrow(() -> AppException.forbidden("NOT_MEMBER", "Not a member of this conversation"));
            if (!actor.getRole().isAdminOrOwner()) {
                throw AppException.forbidden("NOT_ADMIN", "Only admins or the owner can delete others' messages");
            }
        }

        msg.setDeletedAt(Instant.now());
        messageRepository.save(msg);
        events.publishEvent(new MessageSentEvent(msg.getConversationId(), msg.getId(), MessageSentEvent.Kind.DELETED));
        deletedCounter.increment();
    }

    // -------- history / read --------

    @Transactional(readOnly = true)
    public List<MessageResponse> loadHistory(AppUserPrincipal me, UUID conversationId, UUID before, int size) {
        conversationOrThrow(conversationId);
        ensureParticipant(conversationId, me.id());
        int capped = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(0, capped);
        List<Message> page;
        if (before == null) {
            page = messageRepository.findNewest(conversationId, pageable);
        } else {
            Message cursor = messageOrThrow(before);
            if (!cursor.getConversationId().equals(conversationId)) {
                throw AppException.badRequest("CURSOR_MISMATCH", "Cursor message is in a different conversation");
            }
            page = messageRepository.findBefore(conversationId, cursor.getCreatedAt(), cursor.getId(), pageable);
        }
        return enrich(page);
    }

    /**
     * Reconnect catch-up: messages strictly newer than the given cursor,
     * oldest-to-newest so the client can apply them in order.
     */
    @Transactional(readOnly = true)
    public List<MessageResponse> loadSince(AppUserPrincipal me, UUID conversationId, UUID since, int size) {
        conversationOrThrow(conversationId);
        ensureParticipant(conversationId, me.id());
        Message cursor = messageOrThrow(since);
        if (!cursor.getConversationId().equals(conversationId)) {
            throw AppException.badRequest("CURSOR_MISMATCH", "Cursor message is in a different conversation");
        }
        int capped = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        List<Message> page = messageRepository.findAfter(
                conversationId, cursor.getCreatedAt(), cursor.getId(), PageRequest.of(0, capped));
        return enrich(page);
    }

    @Transactional
    public MarkReadResponse markRead(AppUserPrincipal me, UUID conversationId, UUID messageId) {
        conversationOrThrow(conversationId);
        ConversationParticipant membership = participantRepository
                .findByIdConversationIdAndIdUserId(conversationId, me.id())
                .orElseThrow(() -> AppException.forbidden("NOT_MEMBER", "Not a member of this conversation"));

        UUID targetId = messageId;
        if (targetId == null) {
            List<Message> latest = messageRepository.findLatest(conversationId, PageRequest.of(0, 1));
            if (latest.isEmpty()) {
                membership.setLastReadMessageId(null);
                participantRepository.save(membership);
                return new MarkReadResponse(null, 0);
            }
            targetId = latest.get(0).getId();
        } else {
            Message msg = messageOrThrow(targetId);
            if (!msg.getConversationId().equals(conversationId)) {
                throw AppException.badRequest("CURSOR_MISMATCH", "Message is not in this conversation");
            }
        }

        membership.setLastReadMessageId(targetId);
        participantRepository.save(membership);
        long unread = computeUnread(conversationId, me.id(), targetId);
        return new MarkReadResponse(targetId, unread);
    }

    @Transactional(readOnly = true)
    public long computeUnread(UUID conversationId, UUID viewerId, UUID lastReadId) {
        if (lastReadId == null) {
            return messageRepository.countUnreadTotal(conversationId, viewerId);
        }
        Optional<Message> cursor = messageRepository.findById(lastReadId);
        if (cursor.isEmpty()) {
            return messageRepository.countUnreadTotal(conversationId, viewerId);
        }
        return messageRepository.countUnreadAfter(
                conversationId, viewerId, cursor.get().getCreatedAt(), cursor.get().getId());
    }

    @Transactional(readOnly = true)
    public Optional<Message> latestMessage(UUID conversationId) {
        List<Message> latest = messageRepository.findLatest(conversationId, PageRequest.of(0, 1));
        return latest.isEmpty() ? Optional.empty() : Optional.of(latest.get(0));
    }

    // -------- enrichment --------

    public List<MessageResponse> enrich(List<Message> messages) {
        if (messages.isEmpty()) return List.of();

        Set<UUID> replyIds = messages.stream()
                .map(Message::getReplyToId)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, Message> replies = replyIds.isEmpty() ? Map.of() :
                messageRepository.findAllById(replyIds).stream()
                        .collect(Collectors.toMap(Message::getId, m -> m));

        Set<UUID> senderIds = messages.stream()
                .flatMap(m -> java.util.stream.Stream.concat(
                        m.getSenderId() == null ? java.util.stream.Stream.empty() : java.util.stream.Stream.of(m.getSenderId()),
                        replies.values().stream().map(Message::getSenderId).filter(java.util.Objects::nonNull)))
                .collect(Collectors.toSet());
        Map<UUID, User> users = senderIds.isEmpty() ? Map.of() :
                userRepository.findAllById(senderIds).stream()
                        .collect(Collectors.toMap(User::getId, u -> u));

        Set<UUID> messageIds = messages.stream().map(Message::getId).collect(Collectors.toSet());
        Map<UUID, List<AttachmentResponse>> attachmentsByMsg = attachmentService.toResponsesByMessageId(messageIds);

        return messages.stream()
                .map(m -> toResponse(
                        m,
                        m.getReplyToId() == null ? null : replies.get(m.getReplyToId()),
                        users,
                        attachmentsByMsg.getOrDefault(m.getId(), List.of())))
                .toList();
    }

    private MessageResponse toResponse(Message m,
                                       Message reply,
                                       Map<UUID, User> users,
                                       List<AttachmentResponse> attachments) {
        boolean deleted = m.getDeletedAt() != null;
        MessageResponse.ReplyTo replyTo = null;
        if (m.getReplyToId() != null) {
            if (reply == null) {
                replyTo = new MessageResponse.ReplyTo(m.getReplyToId(), null, "[deleted user]", null, true);
            } else {
                boolean replyDeleted = reply.getDeletedAt() != null;
                replyTo = new MessageResponse.ReplyTo(
                        reply.getId(),
                        reply.getSenderId(),
                        usernameFor(reply.getSenderId(), users),
                        replyDeleted ? null : snippet(reply.getContent()),
                        replyDeleted);
            }
        }
        return new MessageResponse(
                m.getId(),
                m.getConversationId(),
                m.getSenderId(),
                usernameFor(m.getSenderId(), users),
                deleted ? null : m.getContent(),
                m.getEditedAt() != null,
                deleted,
                m.getCreatedAt(),
                m.getEditedAt(),
                replyTo,
                attachments);
    }

    public Map<UUID, MessageResponse> enrichById(Collection<Message> messages) {
        if (messages.isEmpty()) return Collections.emptyMap();
        return enrich(List.copyOf(messages)).stream()
                .collect(Collectors.toMap(MessageResponse::id, r -> r));
    }

    // -------- helpers --------

    private void validateContent(String content) {
        if (content == null || content.isBlank()) {
            throw AppException.badRequest("EMPTY_CONTENT", "Message content must not be empty");
        }
        if (content.getBytes(StandardCharsets.UTF_8).length > MAX_CONTENT_BYTES) {
            throw AppException.badRequest("CONTENT_TOO_LARGE", "Message exceeds 3 KB UTF-8 limit");
        }
    }

    private Conversation conversationOrThrow(UUID id) {
        return conversationRepository.findById(id)
                .orElseThrow(() -> AppException.notFound("CONVERSATION_NOT_FOUND", "Conversation not found"));
    }

    private Message messageOrThrow(UUID id) {
        return messageRepository.findById(id)
                .orElseThrow(() -> AppException.notFound("MESSAGE_NOT_FOUND", "Message not found"));
    }

    private void ensureParticipant(UUID conversationId, UUID userId) {
        if (!participantRepository.existsMembership(conversationId, userId)) {
            throw AppException.forbidden("NOT_MEMBER", "Not a member of this conversation");
        }
    }

    private void ensureDmSendAllowed(UUID conversationId, UUID meId) {
        UUID otherId = participantRepository.findByIdConversationId(conversationId).stream()
                .map(ConversationParticipant::userId)
                .filter(id -> !id.equals(meId))
                .findFirst()
                .orElse(null);
        if (otherId == null) return; // defensive: one-sided DM shouldn't exist
        if (friendshipService.isBlockedBetween(meId, otherId)) {
            throw AppException.forbidden("BLOCKED", "Cannot send while a block is in place");
        }
        if (!friendshipService.areAcceptedFriends(meId, otherId)) {
            throw AppException.forbidden("NOT_FRIENDS", "You must be friends to send a direct message");
        }
    }

    private String usernameFor(UUID userId, Map<UUID, User> users) {
        if (userId == null) return "[deleted user]";
        User u = users.get(userId);
        if (u == null) return "[deleted user]";
        if (u.getDeletedAt() != null) return "[deleted user]";
        return u.getUsername();
    }

    private String snippet(String content) {
        if (content == null) return null;
        return content.length() <= PREVIEW_CHARS ? content : content.substring(0, PREVIEW_CHARS) + "…";
    }

    static int maxContentBytes() { return MAX_CONTENT_BYTES; }
    static int previewChars() { return PREVIEW_CHARS; }
}
