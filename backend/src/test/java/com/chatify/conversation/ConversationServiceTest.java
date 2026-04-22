package com.chatify.conversation;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.conversation.dto.ConversationSummary;
import com.chatify.conversation.dto.ConversationView;
import com.chatify.conversation.entity.Conversation;
import com.chatify.conversation.entity.ConversationParticipant;
import com.chatify.conversation.entity.ConversationParticipantId;
import com.chatify.conversation.entity.PersonalDmPair;
import com.chatify.conversation.entity.PersonalDmPairId;
import com.chatify.conversation.repository.ConversationParticipantRepository;
import com.chatify.conversation.repository.ConversationRepository;
import com.chatify.conversation.repository.PersonalDmPairRepository;
import com.chatify.message.MessageService;
import com.chatify.message.entity.Message;
import com.chatify.room.RoomVisibility;
import com.chatify.room.entity.Room;
import com.chatify.room.repository.RoomRepository;
import com.chatify.user.User;
import com.chatify.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ConversationServiceTest {

    @Mock ConversationRepository conversationRepository;
    @Mock ConversationParticipantRepository participantRepository;
    @Mock PersonalDmPairRepository dmPairRepository;
    @Mock RoomRepository roomRepository;
    @Mock UserRepository userRepository;
    @Mock MessageService messageService;
    @Mock PlatformTransactionManager txManager;

    private ConversationService service;
    private AppUserPrincipal me;

    @BeforeEach
    void setUp() {
        // TransactionTemplate.execute calls txManager.getTransaction(...) and commit(...) around the callback.
        // Only the DM-create paths actually invoke this, so lenient is fine for the rest.
        lenient().when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new ConversationService(
                conversationRepository, participantRepository, dmPairRepository,
                roomRepository, userRepository, messageService, txManager);
        me = new AppUserPrincipal(UUID.randomUUID(), "alice");
    }

    private User user(UUID id, String username, Instant deletedAt) {
        return User.builder().id(id).username(username).email(username + "@x.com")
                .passwordHash("h").deletedAt(deletedAt).build();
    }

    private Conversation conversation(UUID id, ConversationType type) {
        return Conversation.builder()
                .id(id)
                .type(type)
                .createdAt(Instant.now().minusSeconds(100))
                .build();
    }

    private ConversationParticipant participant(UUID convId, UUID userId, ParticipantRole role) {
        ConversationParticipant p = ConversationParticipant.builder()
                .id(new ConversationParticipantId(convId, userId))
                .role(role)
                .joinedAt(Instant.now())
                .build();
        return p;
    }

    // -------- resolveOrCreateDm --------

    @Test
    void resolveOrCreateDmExistingPairReturnsExisting() {
        UUID otherId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        User other = user(otherId, "bob", null);
        PersonalDmPairId pid = PersonalDmPairId.ordered(me.id(), otherId);
        PersonalDmPair existing = PersonalDmPair.builder()
                .id(pid)
                .conversationId(convId)
                .createdAt(Instant.now())
                .build();

        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(other));
        when(dmPairRepository.findById(pid)).thenReturn(Optional.of(existing));
        when(participantRepository.findByIdConversationIdAndIdUserId(convId, me.id()))
                .thenReturn(Optional.of(participant(convId, me.id(), ParticipantRole.MEMBER)));
        when(conversationRepository.findById(convId))
                .thenReturn(Optional.of(conversation(convId, ConversationType.PERSONAL)));
        when(participantRepository.countByIdConversationId(convId)).thenReturn(2L);
        when(messageService.computeUnread(any(), any(), any())).thenReturn(0L);

        ConversationView v = service.resolveOrCreateDm(me, "bob");

        assertThat(v.type()).isEqualTo(ConversationType.PERSONAL);
        assertThat(v.dm().otherUsername()).isEqualTo("bob");
        assertThat(v.id()).isEqualTo(convId);
    }

    @Test
    void resolveOrCreateDmCreatesNewPairWhenMissing() {
        UUID otherId = UUID.randomUUID();
        User other = user(otherId, "bob", null);
        PersonalDmPairId pid = PersonalDmPairId.ordered(me.id(), otherId);

        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(other));
        when(dmPairRepository.findById(pid)).thenReturn(Optional.empty());
        when(conversationRepository.save(any(Conversation.class))).thenAnswer(inv -> {
            Conversation c = inv.getArgument(0);
            c.setId(UUID.randomUUID());
            c.setCreatedAt(Instant.now());
            return c;
        });
        when(dmPairRepository.save(any(PersonalDmPair.class))).thenAnswer(inv -> inv.getArgument(0));
        // After create, buildDmView needs: membership, conversation, count, unread
        when(participantRepository.findByIdConversationIdAndIdUserId(any(), any()))
                .thenAnswer(inv -> {
                    UUID cid = inv.getArgument(0);
                    return Optional.of(participant(cid, me.id(), ParticipantRole.MEMBER));
                });
        when(conversationRepository.findById(any()))
                .thenAnswer(inv -> Optional.of(conversation(inv.getArgument(0), ConversationType.PERSONAL)));
        when(participantRepository.countByIdConversationId(any())).thenReturn(2L);
        when(messageService.computeUnread(any(), any(), any())).thenReturn(0L);

        ConversationView v = service.resolveOrCreateDm(me, "bob");

        assertThat(v.type()).isEqualTo(ConversationType.PERSONAL);
        assertThat(v.dm().otherUserId()).isEqualTo(otherId);
    }

    @Test
    void resolveOrCreateDmRaceFallsBackToReadAfterIntegrityViolation() {
        UUID otherId = UUID.randomUUID();
        UUID convIdFromWinner = UUID.randomUUID();
        User other = user(otherId, "bob", null);
        PersonalDmPairId pid = PersonalDmPairId.ordered(me.id(), otherId);

        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(other));
        // First call: not there; second call (after race catch): there.
        when(dmPairRepository.findById(pid))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(PersonalDmPair.builder()
                        .id(pid)
                        .conversationId(convIdFromWinner)
                        .createdAt(Instant.now())
                        .build()));
        // During createDmConversation, conversationRepository.save is what throws the race.
        when(conversationRepository.save(any(Conversation.class)))
                .thenThrow(new DataIntegrityViolationException("race"));

        // buildDmView uses conversation + membership for the winner's convId
        when(participantRepository.findByIdConversationIdAndIdUserId(convIdFromWinner, me.id()))
                .thenReturn(Optional.of(participant(convIdFromWinner, me.id(), ParticipantRole.MEMBER)));
        when(conversationRepository.findById(convIdFromWinner))
                .thenReturn(Optional.of(conversation(convIdFromWinner, ConversationType.PERSONAL)));
        when(participantRepository.countByIdConversationId(convIdFromWinner)).thenReturn(2L);
        when(messageService.computeUnread(any(), any(), any())).thenReturn(0L);

        ConversationView v = service.resolveOrCreateDm(me, "bob");
        assertThat(v.id()).isEqualTo(convIdFromWinner);
    }

    @Test
    void resolveOrCreateDmRaceButPairStillMissingRethrows() {
        UUID otherId = UUID.randomUUID();
        User other = user(otherId, "bob", null);
        PersonalDmPairId pid = PersonalDmPairId.ordered(me.id(), otherId);

        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(other));
        when(dmPairRepository.findById(pid)).thenReturn(Optional.empty());
        when(conversationRepository.save(any(Conversation.class)))
                .thenThrow(new DataIntegrityViolationException("race"));

        assertThatThrownBy(() -> service.resolveOrCreateDm(me, "bob"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void resolveOrCreateDmSelfRejected() {
        User self = user(me.id(), "alice", null);
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(self));

        assertThatThrownBy(() -> service.resolveOrCreateDm(me, "alice"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CANNOT_DM_SELF"));
    }

    @Test
    void resolveOrCreateDmUnknownUserRejected() {
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.resolveOrCreateDm(me, "ghost"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("USER_NOT_FOUND"));
    }

    @Test
    void resolveOrCreateDmSoftDeletedUserRejected() {
        User other = user(UUID.randomUUID(), "bob", Instant.now());
        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> service.resolveOrCreateDm(me, "bob"))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("USER_NOT_FOUND"));
    }

    // -------- getView --------

    @Test
    void getViewForRoomReturnsRoomDetails() {
        UUID convId = UUID.randomUUID();
        Conversation c = conversation(convId, ConversationType.ROOM);
        ConversationParticipant p = participant(convId, me.id(), ParticipantRole.MEMBER);
        Room r = Room.builder()
                .conversationId(convId)
                .name("myRoom")
                .description("desc")
                .visibility(RoomVisibility.PUBLIC)
                .updatedAt(Instant.now())
                .build();
        when(conversationRepository.findById(convId)).thenReturn(Optional.of(c));
        when(participantRepository.findByIdConversationIdAndIdUserId(convId, me.id()))
                .thenReturn(Optional.of(p));
        when(participantRepository.countByIdConversationId(convId)).thenReturn(5L);
        when(messageService.computeUnread(convId, me.id(), null)).thenReturn(3L);
        when(roomRepository.findById(convId)).thenReturn(Optional.of(r));

        ConversationView v = service.getView(me, convId);

        assertThat(v.type()).isEqualTo(ConversationType.ROOM);
        assertThat(v.room().name()).isEqualTo("myRoom");
        assertThat(v.unreadCount()).isEqualTo(3L);
        assertThat(v.memberCount()).isEqualTo(5L);
        assertThat(v.dm()).isNull();
    }

    @Test
    void getViewForPersonalReturnsDmDetails() {
        UUID convId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        when(conversationRepository.findById(convId))
                .thenReturn(Optional.of(conversation(convId, ConversationType.PERSONAL)));
        when(participantRepository.findByIdConversationIdAndIdUserId(convId, me.id()))
                .thenReturn(Optional.of(participant(convId, me.id(), ParticipantRole.MEMBER)));
        when(participantRepository.countByIdConversationId(convId)).thenReturn(2L);
        when(messageService.computeUnread(convId, me.id(), null)).thenReturn(0L);
        when(participantRepository.findByIdConversationId(convId)).thenReturn(List.of(
                participant(convId, me.id(), ParticipantRole.MEMBER),
                participant(convId, otherId, ParticipantRole.MEMBER)));
        when(userRepository.findById(otherId)).thenReturn(Optional.of(user(otherId, "bob", null)));

        ConversationView v = service.getView(me, convId);

        assertThat(v.type()).isEqualTo(ConversationType.PERSONAL);
        assertThat(v.dm().otherUsername()).isEqualTo("bob");
        assertThat(v.room()).isNull();
    }

    @Test
    void getViewForPersonalWithDeletedOtherRendersDeletedUser() {
        UUID convId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        when(conversationRepository.findById(convId))
                .thenReturn(Optional.of(conversation(convId, ConversationType.PERSONAL)));
        when(participantRepository.findByIdConversationIdAndIdUserId(convId, me.id()))
                .thenReturn(Optional.of(participant(convId, me.id(), ParticipantRole.MEMBER)));
        when(participantRepository.countByIdConversationId(convId)).thenReturn(2L);
        when(messageService.computeUnread(convId, me.id(), null)).thenReturn(0L);
        when(participantRepository.findByIdConversationId(convId)).thenReturn(List.of(
                participant(convId, me.id(), ParticipantRole.MEMBER),
                participant(convId, otherId, ParticipantRole.MEMBER)));
        when(userRepository.findById(otherId)).thenReturn(Optional.of(user(otherId, "bob", Instant.now())));

        ConversationView v = service.getView(me, convId);
        assertThat(v.dm().otherUsername()).isEqualTo("[deleted user]");
    }

    @Test
    void getViewConversationMissingThrows() {
        UUID convId = UUID.randomUUID();
        when(conversationRepository.findById(convId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getView(me, convId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CONVERSATION_NOT_FOUND"));
    }

    @Test
    void getViewNonMemberTreatedAsNotFound() {
        UUID convId = UUID.randomUUID();
        when(conversationRepository.findById(convId))
                .thenReturn(Optional.of(conversation(convId, ConversationType.ROOM)));
        when(participantRepository.findByIdConversationIdAndIdUserId(convId, me.id()))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getView(me, convId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CONVERSATION_NOT_FOUND"));
    }

    // -------- listMyConversations --------

    @Test
    void listMyConversationsEmpty() {
        when(participantRepository.findByIdUserId(me.id())).thenReturn(List.of());
        assertThat(service.listMyConversations(me)).isEmpty();
    }

    @Test
    void listMyConversationsSortsByLatestMessageDesc() {
        UUID conv1 = UUID.randomUUID();
        UUID conv2 = UUID.randomUUID();

        when(participantRepository.findByIdUserId(me.id())).thenReturn(List.of(
                participant(conv1, me.id(), ParticipantRole.OWNER),
                participant(conv2, me.id(), ParticipantRole.MEMBER)));
        when(conversationRepository.findAllById(any())).thenReturn(List.of(
                conversation(conv1, ConversationType.ROOM),
                conversation(conv2, ConversationType.ROOM)));
        Room r1 = Room.builder().conversationId(conv1).name("A")
                .description(null).visibility(RoomVisibility.PUBLIC)
                .updatedAt(Instant.now()).build();
        Room r2 = Room.builder().conversationId(conv2).name("B")
                .description(null).visibility(RoomVisibility.PUBLIC)
                .updatedAt(Instant.now()).build();
        when(roomRepository.findAllById(any())).thenReturn(List.of(r1, r2));

        // conv1 has an older message; conv2 has a newer — conv2 should sort first.
        Message older = Message.builder().id(UUID.randomUUID()).conversationId(conv1)
                .senderId(me.id()).content("old").createdAt(Instant.now().minusSeconds(100)).build();
        Message newer = Message.builder().id(UUID.randomUUID()).conversationId(conv2)
                .senderId(me.id()).content("new").createdAt(Instant.now().minusSeconds(1)).build();
        when(messageService.latestMessage(conv1)).thenReturn(Optional.of(older));
        when(messageService.latestMessage(conv2)).thenReturn(Optional.of(newer));
        when(messageService.computeUnread(any(), any(), any())).thenReturn(0L);
        when(userRepository.findById(me.id())).thenReturn(Optional.of(user(me.id(), "alice", null)));

        List<ConversationSummary> out = service.listMyConversations(me);

        assertThat(out).hasSize(2);
        assertThat(out.get(0).displayName()).isEqualTo("B"); // newest first
        assertThat(out.get(1).displayName()).isEqualTo("A");
    }

    @Test
    void listMyConversationsHandlesMissingRoomAndUnknownDm() {
        UUID conv1 = UUID.randomUUID(); // room but roomRepo returns empty
        UUID conv2 = UUID.randomUUID(); // personal with missing counterpart
        UUID otherId = UUID.randomUUID();

        when(participantRepository.findByIdUserId(me.id())).thenReturn(List.of(
                participant(conv1, me.id(), ParticipantRole.MEMBER),
                participant(conv2, me.id(), ParticipantRole.MEMBER)));
        when(conversationRepository.findAllById(any())).thenReturn(List.of(
                conversation(conv1, ConversationType.ROOM),
                conversation(conv2, ConversationType.PERSONAL)));
        when(roomRepository.findAllById(any())).thenReturn(List.of()); // no room row for conv1
        when(participantRepository.findByIdConversationId(conv2)).thenReturn(List.of(
                participant(conv2, me.id(), ParticipantRole.MEMBER),
                participant(conv2, otherId, ParticipantRole.MEMBER)));
        // otherId user missing from lookup
        when(userRepository.findAllById(any())).thenReturn(List.of());
        when(messageService.latestMessage(any())).thenReturn(Optional.empty());
        when(messageService.computeUnread(any(), any(), any())).thenReturn(0L);

        List<ConversationSummary> out = service.listMyConversations(me);

        assertThat(out).hasSize(2);
        ConversationSummary unknownRoom = out.stream()
                .filter(s -> s.id().equals(conv1)).findFirst().orElseThrow();
        assertThat(unknownRoom.displayName()).isEqualTo("[unknown room]");
        ConversationSummary unknownDm = out.stream()
                .filter(s -> s.id().equals(conv2)).findFirst().orElseThrow();
        assertThat(unknownDm.displayName()).isEqualTo("[deleted user]");
    }

    @Test
    void listMyConversationsTruncatesLongPreviewWithEllipsis() {
        UUID convId = UUID.randomUUID();
        when(participantRepository.findByIdUserId(me.id())).thenReturn(List.of(
                participant(convId, me.id(), ParticipantRole.MEMBER)));
        when(conversationRepository.findAllById(any())).thenReturn(List.of(
                conversation(convId, ConversationType.ROOM)));
        when(roomRepository.findAllById(any())).thenReturn(List.of(
                Room.builder().conversationId(convId).name("R").description(null)
                        .visibility(RoomVisibility.PUBLIC).updatedAt(Instant.now()).build()));

        String long1 = "x".repeat(200);
        Message msg = Message.builder()
                .id(UUID.randomUUID()).conversationId(convId)
                .senderId(me.id()).content(long1)
                .createdAt(Instant.now()).build();
        when(messageService.latestMessage(convId)).thenReturn(Optional.of(msg));
        when(messageService.computeUnread(any(), any(), any())).thenReturn(0L);
        when(userRepository.findById(me.id())).thenReturn(Optional.of(user(me.id(), "alice", null)));

        List<ConversationSummary> out = service.listMyConversations(me);
        assertThat(out.get(0).lastMessage().snippet()).endsWith("…");
        assertThat(out.get(0).lastMessage().snippet()).hasSize(141);
    }

    @Test
    void listMyConversationsPreviewWithDeletedSenderFallsBackToDeletedUser() {
        UUID convId = UUID.randomUUID();
        UUID deletedSender = UUID.randomUUID();
        when(participantRepository.findByIdUserId(me.id())).thenReturn(List.of(
                participant(convId, me.id(), ParticipantRole.MEMBER)));
        when(conversationRepository.findAllById(any())).thenReturn(List.of(
                conversation(convId, ConversationType.ROOM)));
        when(roomRepository.findAllById(any())).thenReturn(List.of(
                Room.builder().conversationId(convId).name("R").description(null)
                        .visibility(RoomVisibility.PUBLIC).updatedAt(Instant.now()).build()));
        Message msg = Message.builder()
                .id(UUID.randomUUID()).conversationId(convId)
                .senderId(deletedSender).content("hi")
                .createdAt(Instant.now()).build();
        when(messageService.latestMessage(convId)).thenReturn(Optional.of(msg));
        when(messageService.computeUnread(any(), any(), any())).thenReturn(0L);
        when(userRepository.findById(deletedSender)).thenReturn(Optional.empty());

        List<ConversationSummary> out = service.listMyConversations(me);
        assertThat(out.get(0).lastMessage().senderUsername()).isEqualTo("[deleted user]");
    }
}
