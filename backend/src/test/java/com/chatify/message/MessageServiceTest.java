package com.chatify.message;

import com.chatify.attachment.AttachmentService;
import com.chatify.attachment.dto.AttachmentResponse;
import com.chatify.attachment.entity.Attachment;
import com.chatify.attachment.repository.AttachmentRepository;
import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.common.metrics.ChatifyMetrics;
import com.chatify.conversation.ConversationType;
import com.chatify.conversation.ParticipantRole;
import com.chatify.conversation.entity.Conversation;
import com.chatify.conversation.entity.ConversationParticipant;
import com.chatify.conversation.entity.ConversationParticipantId;
import com.chatify.conversation.repository.ConversationParticipantRepository;
import com.chatify.conversation.repository.ConversationRepository;
import com.chatify.friendship.FriendshipService;
import com.chatify.message.dto.EditMessageRequest;
import com.chatify.message.dto.MarkReadResponse;
import com.chatify.message.dto.MessageResponse;
import com.chatify.message.dto.SendMessageRequest;
import com.chatify.message.entity.Message;
import com.chatify.message.repository.MessageRepository;
import com.chatify.user.User;
import com.chatify.user.UserRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MessageServiceTest {

    @Mock MessageRepository messageRepository;
    @Mock ConversationRepository conversationRepository;
    @Mock ConversationParticipantRepository participantRepository;
    @Mock UserRepository userRepository;
    @Mock ApplicationEventPublisher events;
    @Mock AttachmentService attachmentService;
    @Mock AttachmentRepository attachmentRepository;
    @Mock FriendshipService friendshipService;

    private MessageService service;
    private AppUserPrincipal me;
    private UUID conversationId;

    @BeforeEach
    void setUp() {
        ChatifyMetrics metrics = new ChatifyMetrics(new SimpleMeterRegistry(), mock(SimpUserRegistry.class));
        service = new MessageService(
                messageRepository, conversationRepository, participantRepository,
                userRepository, events, attachmentService, attachmentRepository,
                friendshipService, metrics);
        me = new AppUserPrincipal(UUID.randomUUID(), "alice");
        conversationId = UUID.randomUUID();
    }

    private Conversation conv(ConversationType type) {
        return Conversation.builder()
                .id(conversationId)
                .type(type)
                .createdAt(Instant.now().minusSeconds(100))
                .build();
    }

    private Message msg(UUID id, UUID convId, UUID sender, String content) {
        return Message.builder()
                .id(id)
                .conversationId(convId)
                .senderId(sender)
                .content(content)
                .createdAt(Instant.now())
                .build();
    }

    private ConversationParticipant participant(UUID userId, ParticipantRole role) {
        return ConversationParticipant.builder()
                .id(new ConversationParticipantId(conversationId, userId))
                .role(role)
                .joinedAt(Instant.now())
                .build();
    }

    private void stubSaveReturnsArg() {
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            if (m.getId() == null) m.setId(UUID.randomUUID());
            return m;
        });
    }

    // ============== sendMessage ==============

    @Test
    void sendMessageRoomHappyPathPersistsAndPublishes() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(true);
        when(attachmentService.toResponsesByMessageId(any())).thenReturn(Map.of());
        when(userRepository.findAllById(any())).thenReturn(List.of(
                User.builder().id(me.id()).username("alice").email("a").passwordHash("h").build()));
        stubSaveReturnsArg();

        MessageResponse resp = service.sendMessage(me, conversationId, new SendMessageRequest("hello", null));

        assertThat(resp.content()).isEqualTo("hello");
        assertThat(resp.senderUsername()).isEqualTo("alice");

        ArgumentCaptor<MessageSentEvent> cap = ArgumentCaptor.forClass(MessageSentEvent.class);
        verify(events).publishEvent(cap.capture());
        assertThat(cap.getValue().kind()).isEqualTo(MessageSentEvent.Kind.CREATED);
    }

    @Test
    void sendMessageToDmWithBlockThrows() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.PERSONAL)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(true);
        UUID otherId = UUID.randomUUID();
        when(participantRepository.findByIdConversationId(conversationId))
                .thenReturn(List.of(participant(me.id(), ParticipantRole.MEMBER),
                        participant(otherId, ParticipantRole.MEMBER)));
        when(friendshipService.isBlockedBetween(me.id(), otherId)).thenReturn(true);

        assertThatThrownBy(() -> service.sendMessage(me, conversationId,
                new SendMessageRequest("hi", null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("BLOCKED"));
    }

    @Test
    void sendMessageToDmWithoutFriendshipThrows() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.PERSONAL)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(true);
        UUID otherId = UUID.randomUUID();
        when(participantRepository.findByIdConversationId(conversationId))
                .thenReturn(List.of(participant(me.id(), ParticipantRole.MEMBER),
                        participant(otherId, ParticipantRole.MEMBER)));
        when(friendshipService.isBlockedBetween(me.id(), otherId)).thenReturn(false);
        when(friendshipService.areAcceptedFriends(me.id(), otherId)).thenReturn(false);

        assertThatThrownBy(() -> service.sendMessage(me, conversationId,
                new SendMessageRequest("hi", null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_FRIENDS"));
    }

    @Test
    void sendMessageMissingConversationThrows() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.sendMessage(me, conversationId,
                new SendMessageRequest("hi", null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CONVERSATION_NOT_FOUND"));
    }

    @Test
    void sendMessageByNonMemberThrows() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(false);
        assertThatThrownBy(() -> service.sendMessage(me, conversationId,
                new SendMessageRequest("hi", null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_MEMBER"));
    }

    @Test
    void sendMessageEmptyContentRejected() {
        assertThatThrownBy(() -> service.sendMessage(me, conversationId,
                new SendMessageRequest("   ", null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("EMPTY_CONTENT"));
    }

    @Test
    void sendMessageOver3KBRejected() {
        String big = "a".repeat(3073); // 3073 ASCII bytes
        assertThatThrownBy(() -> service.sendMessage(me, conversationId,
                new SendMessageRequest(big, null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CONTENT_TOO_LARGE"));
    }

    @Test
    void sendMessageAt3KBExactBoundaryAccepted() {
        String exact = "a".repeat(3072); // exactly 3072 bytes
        assertThat(exact.getBytes(StandardCharsets.UTF_8).length).isEqualTo(3072);
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(true);
        when(attachmentService.toResponsesByMessageId(any())).thenReturn(Map.of());
        when(userRepository.findAllById(any())).thenReturn(List.of());
        stubSaveReturnsArg();

        service.sendMessage(me, conversationId, new SendMessageRequest(exact, null));

        verify(messageRepository).save(any(Message.class));
    }

    @Test
    void sendMessageWithReplyToCrossConversationThrows() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(true);
        UUID replyId = UUID.randomUUID();
        when(messageRepository.findById(replyId))
                .thenReturn(Optional.of(msg(replyId, UUID.randomUUID(), UUID.randomUUID(), "other")));

        assertThatThrownBy(() -> service.sendMessage(me, conversationId,
                new SendMessageRequest("hi", replyId)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("REPLY_CROSS_CONVERSATION"));
    }

    @Test
    void sendMessageWithUnknownReplyThrows() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(true);
        UUID replyId = UUID.randomUUID();
        when(messageRepository.findById(replyId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.sendMessage(me, conversationId,
                new SendMessageRequest("hi", replyId)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("REPLY_NOT_FOUND"));
    }

    // ============== sendMessageWithAttachments ==============

    @Test
    void sendWithAttachmentsRequiresAtLeastOneFile() {
        assertThatThrownBy(() -> service.sendMessageWithAttachments(
                me, conversationId, "hi", null, List.of(), null))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NO_FILES"));
    }

    @Test
    void sendWithAttachmentsAllowsEmptyContent() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(true);
        when(attachmentService.toResponsesByMessageId(any())).thenReturn(Map.of());
        when(userRepository.findAllById(any())).thenReturn(List.of());
        stubSaveReturnsArg();
        MockMultipartFile file = new MockMultipartFile("file", "a.txt",
                "text/plain", "hello".getBytes());
        Attachment att = Attachment.builder()
                .id(UUID.randomUUID())
                .messageId(UUID.randomUUID())
                .originalFilename("a.txt")
                .storedPath("/tmp/a.txt")
                .mimeType("text/plain")
                .sizeBytes(5L)
                .image(false)
                .uploadedAt(Instant.now())
                .build();
        when(attachmentService.storeForMessage(any(), any(), any())).thenReturn(att);

        service.sendMessageWithAttachments(me, conversationId, "   ", null, List.of(file), null);

        verify(attachmentRepository).save(att);
        verify(messageRepository).save(any(Message.class));
    }

    // ============== editMessage ==============

    @Test
    void editMessageHappyPath() {
        UUID msgId = UUID.randomUUID();
        Message existing = msg(msgId, conversationId, me.id(), "old");
        when(messageRepository.findById(msgId)).thenReturn(Optional.of(existing));
        when(attachmentService.toResponsesByMessageId(any())).thenReturn(Map.of());
        when(userRepository.findAllById(any())).thenReturn(List.of(
                User.builder().id(me.id()).username("alice").email("a").passwordHash("h").build()));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));

        MessageResponse resp = service.editMessage(me, msgId, new EditMessageRequest("new"));

        assertThat(existing.getContent()).isEqualTo("new");
        assertThat(existing.getEditedAt()).isNotNull();
        assertThat(resp.edited()).isTrue();

        ArgumentCaptor<MessageSentEvent> cap = ArgumentCaptor.forClass(MessageSentEvent.class);
        verify(events).publishEvent(cap.capture());
        assertThat(cap.getValue().kind()).isEqualTo(MessageSentEvent.Kind.EDITED);
    }

    @Test
    void editMessageByNonAuthorRejected() {
        UUID msgId = UUID.randomUUID();
        Message existing = msg(msgId, conversationId, UUID.randomUUID(), "old");
        when(messageRepository.findById(msgId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.editMessage(me, msgId, new EditMessageRequest("x")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_AUTHOR"));
    }

    @Test
    void editDeletedMessageRejected() {
        UUID msgId = UUID.randomUUID();
        Message existing = msg(msgId, conversationId, me.id(), "old");
        existing.setDeletedAt(Instant.now());
        when(messageRepository.findById(msgId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.editMessage(me, msgId, new EditMessageRequest("x")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("DELETED"));
    }

    @Test
    void editMissingMessageThrows() {
        UUID msgId = UUID.randomUUID();
        when(messageRepository.findById(msgId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.editMessage(me, msgId, new EditMessageRequest("x")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("MESSAGE_NOT_FOUND"));
    }

    // ============== deleteMessage ==============

    @Test
    void deleteMessageByAuthorSoftDeletes() {
        UUID msgId = UUID.randomUUID();
        Message existing = msg(msgId, conversationId, me.id(), "x");
        when(messageRepository.findById(msgId)).thenReturn(Optional.of(existing));

        service.deleteMessage(me, msgId);

        assertThat(existing.getDeletedAt()).isNotNull();
        verify(messageRepository).save(existing);
        ArgumentCaptor<MessageSentEvent> cap = ArgumentCaptor.forClass(MessageSentEvent.class);
        verify(events).publishEvent(cap.capture());
        assertThat(cap.getValue().kind()).isEqualTo(MessageSentEvent.Kind.DELETED);
    }

    @Test
    void deleteAlreadyDeletedIsIdempotent() {
        UUID msgId = UUID.randomUUID();
        Message existing = msg(msgId, conversationId, me.id(), "x");
        existing.setDeletedAt(Instant.now().minusSeconds(10));
        when(messageRepository.findById(msgId)).thenReturn(Optional.of(existing));

        service.deleteMessage(me, msgId);

        verify(messageRepository, never()).save(any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void deleteOthersMessageInPersonalRejected() {
        UUID msgId = UUID.randomUUID();
        Message existing = msg(msgId, conversationId, UUID.randomUUID(), "x");
        when(messageRepository.findById(msgId)).thenReturn(Optional.of(existing));
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.PERSONAL)));

        assertThatThrownBy(() -> service.deleteMessage(me, msgId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_AUTHOR"));
    }

    @Test
    void deleteOthersMessageInRoomByAdminAllowed() {
        UUID msgId = UUID.randomUUID();
        Message existing = msg(msgId, conversationId, UUID.randomUUID(), "x");
        when(messageRepository.findById(msgId)).thenReturn(Optional.of(existing));
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.findByIdConversationIdAndIdUserId(conversationId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.ADMIN)));

        service.deleteMessage(me, msgId);

        assertThat(existing.getDeletedAt()).isNotNull();
    }

    @Test
    void deleteOthersMessageInRoomByMemberRejected() {
        UUID msgId = UUID.randomUUID();
        Message existing = msg(msgId, conversationId, UUID.randomUUID(), "x");
        when(messageRepository.findById(msgId)).thenReturn(Optional.of(existing));
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.findByIdConversationIdAndIdUserId(conversationId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));

        assertThatThrownBy(() -> service.deleteMessage(me, msgId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_ADMIN"));
    }

    @Test
    void deleteOthersMessageInRoomByNonMemberRejected() {
        UUID msgId = UUID.randomUUID();
        Message existing = msg(msgId, conversationId, UUID.randomUUID(), "x");
        when(messageRepository.findById(msgId)).thenReturn(Optional.of(existing));
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.findByIdConversationIdAndIdUserId(conversationId, me.id()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deleteMessage(me, msgId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_MEMBER"));
    }

    // ============== loadHistory ==============

    @Test
    void loadHistoryNoCursorReturnsNewest() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(true);
        Message m1 = msg(UUID.randomUUID(), conversationId, me.id(), "hi");
        when(messageRepository.findNewest(eq(conversationId), any(Pageable.class))).thenReturn(List.of(m1));
        when(attachmentService.toResponsesByMessageId(any())).thenReturn(Map.of());
        when(userRepository.findAllById(any())).thenReturn(List.of(
                User.builder().id(me.id()).username("alice").email("a").passwordHash("h").build()));

        List<MessageResponse> out = service.loadHistory(me, conversationId, null, 50);
        assertThat(out).hasSize(1);
    }

    @Test
    void loadHistoryWithCursorMismatchThrows() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(true);
        UUID cursorId = UUID.randomUUID();
        when(messageRepository.findById(cursorId))
                .thenReturn(Optional.of(msg(cursorId, UUID.randomUUID(), UUID.randomUUID(), "x")));

        assertThatThrownBy(() -> service.loadHistory(me, conversationId, cursorId, 50))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CURSOR_MISMATCH"));
    }

    @Test
    void loadHistorySizeClamped() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(true);
        when(messageRepository.findNewest(any(), any())).thenReturn(List.of());

        service.loadHistory(me, conversationId, null, 500); // over max
        service.loadHistory(me, conversationId, null, 0);   // default

        ArgumentCaptor<Pageable> cap = ArgumentCaptor.forClass(Pageable.class);
        verify(messageRepository, org.mockito.Mockito.times(2)).findNewest(any(), cap.capture());
        assertThat(cap.getAllValues().get(0).getPageSize()).isEqualTo(200);
        assertThat(cap.getAllValues().get(1).getPageSize()).isEqualTo(50);
    }

    @Test
    void loadHistoryByNonMemberRejected() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(false);

        assertThatThrownBy(() -> service.loadHistory(me, conversationId, null, 50))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_MEMBER"));
    }

    // ============== loadSince ==============

    @Test
    void loadSinceCursorMismatchThrows() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(true);
        UUID cursorId = UUID.randomUUID();
        when(messageRepository.findById(cursorId))
                .thenReturn(Optional.of(msg(cursorId, UUID.randomUUID(), UUID.randomUUID(), "x")));

        assertThatThrownBy(() -> service.loadSince(me, conversationId, cursorId, 50))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CURSOR_MISMATCH"));
    }

    @Test
    void loadSinceReturnsAfterCursor() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.existsMembership(conversationId, me.id())).thenReturn(true);
        UUID cursorId = UUID.randomUUID();
        Message cursor = msg(cursorId, conversationId, me.id(), "old");
        when(messageRepository.findById(cursorId)).thenReturn(Optional.of(cursor));
        when(messageRepository.findAfter(eq(conversationId), eq(cursor.getCreatedAt()), eq(cursorId), any()))
                .thenReturn(List.of());

        assertThat(service.loadSince(me, conversationId, cursorId, 10)).isEmpty();
    }

    // ============== markRead ==============

    @Test
    void markReadWithExplicitIdUpdatesMembership() {
        UUID msgId = UUID.randomUUID();
        ConversationParticipant membership = participant(me.id(), ParticipantRole.MEMBER);
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.findByIdConversationIdAndIdUserId(conversationId, me.id()))
                .thenReturn(Optional.of(membership));
        Message m = msg(msgId, conversationId, UUID.randomUUID(), "hi");
        when(messageRepository.findById(msgId)).thenReturn(Optional.of(m));
        when(messageRepository.countUnreadAfter(any(), any(), any(), any())).thenReturn(3L);

        MarkReadResponse r = service.markRead(me, conversationId, msgId);

        assertThat(membership.getLastReadMessageId()).isEqualTo(msgId);
        assertThat(r.lastReadMessageId()).isEqualTo(msgId);
        assertThat(r.unreadCount()).isEqualTo(3L);
    }

    @Test
    void markReadWithNullIdUsesLatestMessage() {
        UUID latestId = UUID.randomUUID();
        ConversationParticipant membership = participant(me.id(), ParticipantRole.MEMBER);
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.findByIdConversationIdAndIdUserId(conversationId, me.id()))
                .thenReturn(Optional.of(membership));
        Message latest = msg(latestId, conversationId, UUID.randomUUID(), "newest");
        when(messageRepository.findLatest(eq(conversationId), any())).thenReturn(List.of(latest));
        when(messageRepository.findById(latestId)).thenReturn(Optional.of(latest));
        when(messageRepository.countUnreadAfter(any(), any(), any(), any())).thenReturn(0L);

        MarkReadResponse r = service.markRead(me, conversationId, null);

        assertThat(r.lastReadMessageId()).isEqualTo(latestId);
    }

    @Test
    void markReadWithNullOnEmptyConversationClearsCursor() {
        ConversationParticipant membership = participant(me.id(), ParticipantRole.MEMBER);
        membership.setLastReadMessageId(UUID.randomUUID());
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.findByIdConversationIdAndIdUserId(conversationId, me.id()))
                .thenReturn(Optional.of(membership));
        when(messageRepository.findLatest(eq(conversationId), any())).thenReturn(List.of());

        MarkReadResponse r = service.markRead(me, conversationId, null);

        assertThat(r.lastReadMessageId()).isNull();
        assertThat(r.unreadCount()).isZero();
        assertThat(membership.getLastReadMessageId()).isNull();
    }

    @Test
    void markReadWithCursorInDifferentConversationThrows() {
        UUID msgId = UUID.randomUUID();
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.findByIdConversationIdAndIdUserId(conversationId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));
        when(messageRepository.findById(msgId))
                .thenReturn(Optional.of(msg(msgId, UUID.randomUUID(), me.id(), "x")));

        assertThatThrownBy(() -> service.markRead(me, conversationId, msgId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CURSOR_MISMATCH"));
    }

    @Test
    void markReadByNonMemberRejected() {
        when(conversationRepository.findById(conversationId)).thenReturn(Optional.of(conv(ConversationType.ROOM)));
        when(participantRepository.findByIdConversationIdAndIdUserId(conversationId, me.id()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.markRead(me, conversationId, null))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_MEMBER"));
    }

    // ============== computeUnread ==============

    @Test
    void computeUnreadWithNullCursorUsesTotal() {
        when(messageRepository.countUnreadTotal(conversationId, me.id())).thenReturn(7L);
        assertThat(service.computeUnread(conversationId, me.id(), null)).isEqualTo(7L);
    }

    @Test
    void computeUnreadWithDeletedCursorFallsBackToTotal() {
        UUID cursorId = UUID.randomUUID();
        when(messageRepository.findById(cursorId)).thenReturn(Optional.empty());
        when(messageRepository.countUnreadTotal(conversationId, me.id())).thenReturn(4L);
        assertThat(service.computeUnread(conversationId, me.id(), cursorId)).isEqualTo(4L);
    }

    @Test
    void computeUnreadWithValidCursorUsesAfter() {
        UUID cursorId = UUID.randomUUID();
        Message cursor = msg(cursorId, conversationId, me.id(), "x");
        when(messageRepository.findById(cursorId)).thenReturn(Optional.of(cursor));
        when(messageRepository.countUnreadAfter(conversationId, me.id(), cursor.getCreatedAt(), cursorId))
                .thenReturn(2L);
        assertThat(service.computeUnread(conversationId, me.id(), cursorId)).isEqualTo(2L);
    }

    // ============== latestMessage ==============

    @Test
    void latestMessageEmpty() {
        when(messageRepository.findLatest(eq(conversationId), any())).thenReturn(List.of());
        assertThat(service.latestMessage(conversationId)).isEmpty();
    }

    @Test
    void latestMessageReturnsFirst() {
        Message m = msg(UUID.randomUUID(), conversationId, me.id(), "latest");
        when(messageRepository.findLatest(eq(conversationId), any())).thenReturn(List.of(m));
        assertThat(service.latestMessage(conversationId)).contains(m);
    }

    // ============== enrich ==============

    @Test
    void enrichEmptyReturnsEmpty() {
        assertThat(service.enrich(List.of())).isEmpty();
    }

    @Test
    void enrichReplyToDeletedShowsDeletedFlagAndNullSnippet() {
        UUID replyId = UUID.randomUUID();
        UUID senderId = UUID.randomUUID();
        Message reply = msg(replyId, conversationId, senderId, "original");
        reply.setDeletedAt(Instant.now());
        UUID mId = UUID.randomUUID();
        Message m = msg(mId, conversationId, me.id(), "thread");
        m.setReplyToId(replyId);
        when(messageRepository.findAllById(Set.of(replyId))).thenReturn(List.of(reply));
        when(userRepository.findAllById(any())).thenReturn(List.of(
                User.builder().id(me.id()).username("alice").email("a").passwordHash("h").build(),
                User.builder().id(senderId).username("bob").email("b").passwordHash("h").build()));
        when(attachmentService.toResponsesByMessageId(any())).thenReturn(Map.of());

        List<MessageResponse> out = service.enrich(List.of(m));

        assertThat(out).hasSize(1);
        MessageResponse.ReplyTo rt = out.get(0).replyTo();
        assertThat(rt).isNotNull();
        assertThat(rt.deleted()).isTrue();
        assertThat(rt.snippet()).isNull();
    }

    @Test
    void enrichReplyTargetMissingRendersDeletedUser() {
        UUID replyId = UUID.randomUUID();
        UUID mId = UUID.randomUUID();
        Message m = msg(mId, conversationId, me.id(), "thread");
        m.setReplyToId(replyId);
        when(messageRepository.findAllById(Set.of(replyId))).thenReturn(List.of()); // missing
        when(userRepository.findAllById(any())).thenReturn(List.of(
                User.builder().id(me.id()).username("alice").email("a").passwordHash("h").build()));
        when(attachmentService.toResponsesByMessageId(any())).thenReturn(Map.of());

        List<MessageResponse> out = service.enrich(List.of(m));

        MessageResponse.ReplyTo rt = out.get(0).replyTo();
        assertThat(rt.deleted()).isTrue();
        assertThat(rt.senderUsername()).isEqualTo("[deleted user]");
    }

    @Test
    void enrichWithSoftDeletedSenderRendersDeletedUser() {
        UUID mId = UUID.randomUUID();
        Message m = msg(mId, conversationId, me.id(), "hi");
        User deletedMe = User.builder().id(me.id()).username("alice")
                .email("a").passwordHash("h").deletedAt(Instant.now()).build();
        when(userRepository.findAllById(any())).thenReturn(List.of(deletedMe));
        when(attachmentService.toResponsesByMessageId(any())).thenReturn(Map.of());

        List<MessageResponse> out = service.enrich(List.of(m));
        assertThat(out.get(0).senderUsername()).isEqualTo("[deleted user]");
    }

    @Test
    void enrichSoftDeletedMessageMasksContent() {
        UUID mId = UUID.randomUUID();
        Message m = msg(mId, conversationId, me.id(), "secret");
        m.setDeletedAt(Instant.now());
        when(userRepository.findAllById(any())).thenReturn(List.of(
                User.builder().id(me.id()).username("alice").email("a").passwordHash("h").build()));
        when(attachmentService.toResponsesByMessageId(any())).thenReturn(Map.of());

        List<MessageResponse> out = service.enrich(List.of(m));
        assertThat(out.get(0).deleted()).isTrue();
        assertThat(out.get(0).content()).isNull();
    }

    @Test
    void enrichLongReplySnippetTruncatesWithEllipsis() {
        UUID replyId = UUID.randomUUID();
        UUID senderId = UUID.randomUUID();
        String long1 = "x".repeat(200);
        Message reply = msg(replyId, conversationId, senderId, long1);
        UUID mId = UUID.randomUUID();
        Message m = msg(mId, conversationId, me.id(), "thread");
        m.setReplyToId(replyId);
        when(messageRepository.findAllById(Set.of(replyId))).thenReturn(List.of(reply));
        when(userRepository.findAllById(any())).thenReturn(List.of(
                User.builder().id(me.id()).username("alice").email("a").passwordHash("h").build(),
                User.builder().id(senderId).username("bob").email("b").passwordHash("h").build()));
        when(attachmentService.toResponsesByMessageId(any())).thenReturn(Map.of());

        MessageResponse.ReplyTo rt = service.enrich(List.of(m)).get(0).replyTo();
        assertThat(rt.snippet()).endsWith("…");
        assertThat(rt.snippet()).hasSize(141); // 140 + ellipsis
    }

    // ============== enrichById ==============

    @Test
    void enrichByIdEmpty() {
        assertThat(service.enrichById(List.of())).isEmpty();
    }

    @Test
    void enrichByIdReturnsKeyedByMessageId() {
        UUID mId = UUID.randomUUID();
        Message m = msg(mId, conversationId, me.id(), "hi");
        when(userRepository.findAllById(any())).thenReturn(List.of(
                User.builder().id(me.id()).username("alice").email("a").passwordHash("h").build()));
        when(attachmentService.toResponsesByMessageId(any())).thenReturn(Map.of());

        Map<UUID, MessageResponse> out = service.enrichById(List.of(m));
        assertThat(out).containsKey(mId);
    }
}
