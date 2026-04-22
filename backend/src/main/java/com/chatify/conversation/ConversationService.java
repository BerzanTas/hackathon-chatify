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
import com.chatify.room.entity.Room;
import com.chatify.room.repository.RoomRepository;
import com.chatify.user.User;
import com.chatify.user.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class ConversationService {

    private static final int PREVIEW_CHARS = 140;

    private final ConversationRepository conversationRepository;
    private final ConversationParticipantRepository participantRepository;
    private final PersonalDmPairRepository dmPairRepository;
    private final RoomRepository roomRepository;
    private final UserRepository userRepository;
    private final MessageService messageService;
    private final TransactionTemplate newTx;

    public ConversationService(ConversationRepository conversationRepository,
                               ConversationParticipantRepository participantRepository,
                               PersonalDmPairRepository dmPairRepository,
                               RoomRepository roomRepository,
                               UserRepository userRepository,
                               MessageService messageService,
                               PlatformTransactionManager txManager) {
        this.conversationRepository = conversationRepository;
        this.participantRepository = participantRepository;
        this.dmPairRepository = dmPairRepository;
        this.roomRepository = roomRepository;
        this.userRepository = userRepository;
        this.messageService = messageService;
        DefaultTransactionDefinition newTxDef = new DefaultTransactionDefinition();
        newTxDef.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.newTx = new TransactionTemplate(txManager, newTxDef);
    }

    // -------- DM resolve / create --------

    public ConversationView resolveOrCreateDm(AppUserPrincipal me, String otherUsername) {
        User other = userRepository.findByUsername(otherUsername.trim())
                .filter(u -> u.getDeletedAt() == null)
                .orElseThrow(() -> AppException.notFound("USER_NOT_FOUND", "User not found"));
        if (other.getId().equals(me.id())) {
            throw AppException.badRequest("CANNOT_DM_SELF", "Cannot start a DM with yourself");
        }

        PersonalDmPairId pairId = PersonalDmPairId.ordered(me.id(), other.getId());
        Optional<PersonalDmPair> existing = dmPairRepository.findById(pairId);
        UUID conversationId = existing.map(PersonalDmPair::getConversationId)
                .orElseGet(() -> createDmConversation(pairId));
        return buildDmView(conversationId, me.id(), other);
    }

    /**
     * DM creation runs in its own transaction so a concurrent creator's unique-
     * constraint violation can be caught and the existing row looked up without
     * rolling back the caller's work.
     */
    private UUID createDmConversation(PersonalDmPairId pairId) {
        try {
            return newTx.execute(status -> {
                Conversation conv = conversationRepository.save(Conversation.builder()
                        .type(ConversationType.PERSONAL)
                        .build());
                dmPairRepository.save(PersonalDmPair.builder()
                        .id(pairId)
                        .conversationId(conv.getId())
                        .build());
                Instant now = Instant.now();
                participantRepository.save(ConversationParticipant.builder()
                        .id(new ConversationParticipantId(conv.getId(), pairId.getUserLowId()))
                        .role(ParticipantRole.MEMBER)
                        .joinedAt(now)
                        .build());
                participantRepository.save(ConversationParticipant.builder()
                        .id(new ConversationParticipantId(conv.getId(), pairId.getUserHighId()))
                        .role(ParticipantRole.MEMBER)
                        .joinedAt(now)
                        .build());
                return conv.getId();
            });
        } catch (DataIntegrityViolationException race) {
            return dmPairRepository.findById(pairId)
                    .map(PersonalDmPair::getConversationId)
                    .orElseThrow(() -> race);
        }
    }

    // -------- unified view --------

    @Transactional(readOnly = true)
    public ConversationView getView(AppUserPrincipal me, UUID conversationId) {
        Conversation conversation = conversationRepository.findById(conversationId)
                .orElseThrow(() -> AppException.notFound("CONVERSATION_NOT_FOUND", "Conversation not found"));
        ConversationParticipant membership = participantRepository
                .findByIdConversationIdAndIdUserId(conversationId, me.id())
                .orElseThrow(() -> AppException.notFound("CONVERSATION_NOT_FOUND", "Conversation not found"));

        long members = participantRepository.countByIdConversationId(conversationId);
        long unread = messageService.computeUnread(conversationId, me.id(), membership.getLastReadMessageId());

        if (conversation.getType() == ConversationType.ROOM) {
            Room room = roomRepository.findById(conversationId)
                    .orElseThrow(() -> AppException.notFound("ROOM_NOT_FOUND", "Room not found"));
            return new ConversationView(
                    conversation.getId(),
                    ConversationType.ROOM,
                    conversation.getCreatedAt(),
                    members,
                    unread,
                    membership.getRole(),
                    new ConversationView.RoomDetails(room.getName(), room.getDescription(),
                            room.getVisibility(), room.getUpdatedAt()),
                    null);
        }

        // PERSONAL
        UUID otherId = otherDmParticipant(conversationId, me.id());
        User other = otherId == null ? null : userRepository.findById(otherId).orElse(null);
        String otherName = (other == null || other.getDeletedAt() != null) ? "[deleted user]" : other.getUsername();
        return new ConversationView(
                conversation.getId(),
                ConversationType.PERSONAL,
                conversation.getCreatedAt(),
                members,
                unread,
                membership.getRole(),
                null,
                new ConversationView.DmDetails(otherId, otherName));
    }

    private ConversationView buildDmView(UUID conversationId, UUID meId, User other) {
        ConversationParticipant membership = participantRepository
                .findByIdConversationIdAndIdUserId(conversationId, meId).orElseThrow();
        Conversation conv = conversationRepository.findById(conversationId).orElseThrow();
        long members = participantRepository.countByIdConversationId(conversationId);
        long unread = messageService.computeUnread(conversationId, meId, membership.getLastReadMessageId());
        String otherName = other.getDeletedAt() != null ? "[deleted user]" : other.getUsername();
        return new ConversationView(
                conv.getId(),
                ConversationType.PERSONAL,
                conv.getCreatedAt(),
                members,
                unread,
                membership.getRole(),
                null,
                new ConversationView.DmDetails(other.getId(), otherName));
    }

    private UUID otherDmParticipant(UUID conversationId, UUID meId) {
        return participantRepository.findByIdConversationId(conversationId).stream()
                .map(ConversationParticipant::userId)
                .filter(id -> !id.equals(meId))
                .findFirst()
                .orElse(null);
    }

    // -------- summary list --------

    @Transactional(readOnly = true)
    public List<ConversationSummary> listMyConversations(AppUserPrincipal me) {
        List<ConversationParticipant> memberships = participantRepository.findByIdUserId(me.id());
        if (memberships.isEmpty()) return List.of();

        List<UUID> convIds = memberships.stream().map(ConversationParticipant::conversationId).toList();
        Map<UUID, Conversation> conversations = conversationRepository.findAllById(convIds).stream()
                .collect(Collectors.toMap(Conversation::getId, c -> c));
        Map<UUID, Room> rooms = roomRepository.findAllById(convIds).stream()
                .collect(Collectors.toMap(Room::getConversationId, r -> r));

        // for DMs: need the other participant's identity
        Set<UUID> dmIds = memberships.stream()
                .map(ConversationParticipant::conversationId)
                .filter(id -> {
                    Conversation c = conversations.get(id);
                    return c != null && c.getType() == ConversationType.PERSONAL;
                })
                .collect(Collectors.toSet());
        Map<UUID, UUID> dmOtherByConv = new java.util.HashMap<>();
        if (!dmIds.isEmpty()) {
            for (UUID id : dmIds) {
                UUID otherId = otherDmParticipant(id, me.id());
                if (otherId != null) dmOtherByConv.put(id, otherId);
            }
        }
        Set<UUID> otherUserIds = Set.copyOf(dmOtherByConv.values());
        Map<UUID, User> users = otherUserIds.isEmpty() ? Map.of() :
                userRepository.findAllById(otherUserIds).stream()
                        .collect(Collectors.toMap(User::getId, u -> u));

        return memberships.stream()
                .map(p -> toSummary(p, conversations.get(p.conversationId()), rooms.get(p.conversationId()),
                        dmOtherByConv.get(p.conversationId()), users, me.id()))
                .filter(java.util.Objects::nonNull)
                .sorted(Comparator
                        .comparing((ConversationSummary s) -> s.lastMessage() == null
                                ? Instant.EPOCH : s.lastMessage().createdAt())
                        .reversed())
                .toList();
    }

    private ConversationSummary toSummary(ConversationParticipant p,
                                          Conversation conv,
                                          Room room,
                                          UUID otherId,
                                          Map<UUID, User> users,
                                          UUID meId) {
        if (conv == null) return null;
        String displayName;
        if (conv.getType() == ConversationType.ROOM) {
            displayName = room == null ? "[unknown room]" : room.getName();
        } else {
            User other = otherId == null ? null : users.get(otherId);
            displayName = (other == null || other.getDeletedAt() != null) ? "[deleted user]" : other.getUsername();
        }
        long unread = messageService.computeUnread(conv.getId(), meId, p.getLastReadMessageId());
        ConversationSummary.MessagePreview preview = messageService.latestMessage(conv.getId())
                .map(m -> previewOf(m, users))
                .orElse(null);
        UUID otherUserId = conv.getType() == ConversationType.PERSONAL ? otherId : null;
        return new ConversationSummary(conv.getId(), conv.getType(), displayName, otherUserId, p.getRole(), unread, preview);
    }

    private ConversationSummary.MessagePreview previewOf(Message m, Map<UUID, User> knownUsers) {
        String username;
        if (m.getSenderId() == null) {
            username = "[deleted user]";
        } else {
            User u = knownUsers.get(m.getSenderId());
            if (u == null) {
                u = userRepository.findById(m.getSenderId()).orElse(null);
            }
            username = (u == null || u.getDeletedAt() != null) ? "[deleted user]" : u.getUsername();
        }
        String body = m.getContent();
        String snippet = body == null ? null :
                (body.length() <= PREVIEW_CHARS ? body : body.substring(0, PREVIEW_CHARS) + "…");
        return new ConversationSummary.MessagePreview(m.getId(), m.getSenderId(), username, snippet, m.getCreatedAt());
    }
}
