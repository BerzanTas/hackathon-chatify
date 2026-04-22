package com.chatify.room;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.conversation.ConversationType;
import com.chatify.conversation.ParticipantRole;
import com.chatify.conversation.entity.Conversation;
import com.chatify.conversation.entity.ConversationParticipant;
import com.chatify.conversation.entity.ConversationParticipantId;
import com.chatify.conversation.repository.ConversationParticipantRepository;
import com.chatify.conversation.repository.ConversationRepository;
import com.chatify.room.dto.BanResponse;
import com.chatify.room.dto.CreateRoomRequest;
import com.chatify.room.dto.InvitationResponse;
import com.chatify.room.dto.InviteUserRequest;
import com.chatify.room.dto.MemberResponse;
import com.chatify.room.dto.RoleUpdateRequest;
import com.chatify.room.dto.RoomCatalogEntry;
import com.chatify.room.dto.RoomResponse;
import com.chatify.room.dto.UpdateRoomRequest;
import com.chatify.room.entity.Room;
import com.chatify.room.entity.RoomBan;
import com.chatify.room.entity.RoomInvitation;
import com.chatify.room.entity.RoomMembershipId;
import com.chatify.room.repository.RoomBanRepository;
import com.chatify.room.repository.RoomInvitationRepository;
import com.chatify.room.repository.RoomRepository;
import com.chatify.user.User;
import com.chatify.user.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class RoomService {

    private final RoomRepository roomRepository;
    private final ConversationRepository conversationRepository;
    private final ConversationParticipantRepository participantRepository;
    private final RoomBanRepository banRepository;
    private final RoomInvitationRepository invitationRepository;
    private final UserRepository userRepository;
    private final com.chatify.attachment.repository.AttachmentRepository attachmentRepository;
    private final org.springframework.context.ApplicationEventPublisher events;

    public RoomService(RoomRepository roomRepository,
                       ConversationRepository conversationRepository,
                       ConversationParticipantRepository participantRepository,
                       RoomBanRepository banRepository,
                       RoomInvitationRepository invitationRepository,
                       UserRepository userRepository,
                       com.chatify.attachment.repository.AttachmentRepository attachmentRepository,
                       org.springframework.context.ApplicationEventPublisher events) {
        this.roomRepository = roomRepository;
        this.conversationRepository = conversationRepository;
        this.participantRepository = participantRepository;
        this.banRepository = banRepository;
        this.invitationRepository = invitationRepository;
        this.userRepository = userRepository;
        this.attachmentRepository = attachmentRepository;
        this.events = events;
    }

    // -------- Rooms --------

    @Transactional
    public RoomResponse createRoom(AppUserPrincipal me, CreateRoomRequest req) {
        if (roomRepository.existsByName(req.name())) {
            throw AppException.conflict("ROOM_NAME_TAKEN", "Room name is already in use");
        }
        Conversation conversation = conversationRepository.save(Conversation.builder()
                .type(ConversationType.ROOM)
                .build());
        Instant now = Instant.now();
        Room room = Room.builder()
                .conversationId(conversation.getId())
                .name(req.name())
                .description(req.description())
                .visibility(req.visibility())
                .updatedAt(now)
                .build();
        roomRepository.save(room);
        participantRepository.save(ConversationParticipant.builder()
                .id(new ConversationParticipantId(conversation.getId(), me.id()))
                .role(ParticipantRole.OWNER)
                .joinedAt(now)
                .build());
        return toResponse(room, conversation.getCreatedAt(), ParticipantRole.OWNER, 1);
    }

    @Transactional(readOnly = true)
    public RoomResponse getRoom(AppUserPrincipal me, UUID roomId) {
        Room room = roomOrThrow(roomId);
        Conversation conversation = conversationRepository.findById(roomId).orElseThrow();
        Optional<ConversationParticipant> membership =
                participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id());
        if (room.getVisibility() == RoomVisibility.PRIVATE && membership.isEmpty()) {
            // private rooms only visible to members
            throw AppException.notFound("ROOM_NOT_FOUND", "Room not found");
        }
        long count = participantRepository.countByIdConversationId(roomId);
        return toResponse(room, conversation.getCreatedAt(),
                membership.map(ConversationParticipant::getRole).orElse(null), count);
    }

    @Transactional
    public RoomResponse updateRoom(AppUserPrincipal me, UUID roomId, UpdateRoomRequest req) {
        Room room = roomOrThrow(roomId);
        ConversationParticipant me_ = membershipOrThrow(roomId, me.id());
        if (me_.getRole() != ParticipantRole.OWNER) {
            throw AppException.forbidden("NOT_OWNER", "Only the owner can update the room");
        }
        if (req.description() != null) {
            room.setDescription(req.description());
        }
        if (req.visibility() != null) {
            room.setVisibility(req.visibility());
        }
        room.setUpdatedAt(Instant.now());
        roomRepository.save(room);
        Conversation conversation = conversationRepository.findById(roomId).orElseThrow();
        long count = participantRepository.countByIdConversationId(roomId);
        return toResponse(room, conversation.getCreatedAt(), ParticipantRole.OWNER, count);
    }

    @Transactional
    public void deleteRoom(AppUserPrincipal me, UUID roomId) {
        roomOrThrow(roomId);
        ConversationParticipant me_ = membershipOrThrow(roomId, me.id());
        if (me_.getRole() != ParticipantRole.OWNER) {
            throw AppException.forbidden("NOT_OWNER", "Only the owner can delete the room");
        }
        // Capture attachment paths before the cascade deletes the rows (§2.4.6).
        List<String> storedPaths = attachmentRepository.findStoredPathsByConversationId(roomId);
        // Delete the conversation; rooms, participants, messages, attachments, bans, invitations cascade.
        conversationRepository.deleteById(roomId);
        events.publishEvent(new RoomDeletedEvent(storedPaths));
    }

    @Transactional(readOnly = true)
    public List<RoomCatalogEntry> publicCatalog(String query, int page, int size) {
        Pageable pageable = PageRequest.of(Math.max(page, 0), clampSize(size));
        String q = query == null || query.isBlank() ? null : query.trim();
        return q == null
                ? roomRepository.findPublicCatalog(pageable)
                : roomRepository.searchPublicCatalog(q, pageable);
    }

    @Transactional(readOnly = true)
    public List<RoomResponse> listMyRooms(AppUserPrincipal me) {
        List<ConversationParticipant> memberships = participantRepository.findByIdUserId(me.id());
        if (memberships.isEmpty()) return List.of();
        List<UUID> roomIds = memberships.stream().map(ConversationParticipant::conversationId).toList();
        Map<UUID, Room> rooms = roomRepository.findAllById(roomIds).stream()
                .collect(Collectors.toMap(Room::getConversationId, r -> r));
        Map<UUID, Conversation> conversations = conversationRepository.findAllById(roomIds).stream()
                .collect(Collectors.toMap(Conversation::getId, c -> c));
        Map<UUID, Long> counts = new HashMap<>();
        for (UUID id : roomIds) counts.put(id, participantRepository.countByIdConversationId(id));
        return memberships.stream()
                .filter(p -> rooms.containsKey(p.conversationId())) // skip non-room conversations (DMs later)
                .map(p -> {
                    Room r = rooms.get(p.conversationId());
                    Conversation c = conversations.get(p.conversationId());
                    return toResponse(r, c.getCreatedAt(), p.getRole(), counts.getOrDefault(p.conversationId(), 0L));
                })
                .sorted(Comparator.comparing(RoomResponse::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    // -------- Membership --------

    @Transactional
    public RoomResponse join(AppUserPrincipal me, UUID roomId) {
        Room room = roomOrThrow(roomId);
        if (banRepository.existsBan(roomId, me.id())) {
            throw AppException.forbidden("ROOM_BANNED", "You are banned from this room");
        }
        if (participantRepository.existsMembership(roomId, me.id())) {
            // already in — idempotent
            return getRoom(me, roomId);
        }
        if (room.getVisibility() == RoomVisibility.PRIVATE) {
            Optional<RoomInvitation> inv = invitationRepository.findByIdRoomIdAndIdUserId(roomId, me.id());
            if (inv.isEmpty()) {
                throw AppException.forbidden("NO_INVITATION", "Private room requires an invitation");
            }
            invitationRepository.delete(inv.get());
        }
        participantRepository.save(ConversationParticipant.builder()
                .id(new ConversationParticipantId(roomId, me.id()))
                .role(ParticipantRole.MEMBER)
                .joinedAt(Instant.now())
                .build());
        return getRoom(me, roomId);
    }

    @Transactional
    public void leave(AppUserPrincipal me, UUID roomId) {
        roomOrThrow(roomId);
        ConversationParticipant me_ = membershipOrThrow(roomId, me.id());
        if (me_.getRole() == ParticipantRole.OWNER) {
            throw AppException.badRequest("OWNER_CANNOT_LEAVE",
                    "Owner cannot leave their own room; delete the room instead");
        }
        participantRepository.delete(me_);
    }

    @Transactional(readOnly = true)
    public List<MemberResponse> listMembers(AppUserPrincipal me, UUID roomId) {
        Room room = roomOrThrow(roomId);
        Optional<ConversationParticipant> viewer =
                participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id());
        if (room.getVisibility() == RoomVisibility.PRIVATE && viewer.isEmpty()) {
            throw AppException.notFound("ROOM_NOT_FOUND", "Room not found");
        }
        return loadMembers(roomId);
    }

    @Transactional
    public void setRole(AppUserPrincipal me, UUID roomId, UUID targetUserId, RoleUpdateRequest req) {
        roomOrThrow(roomId);
        ConversationParticipant actor = membershipOrThrow(roomId, me.id());
        if (!actor.getRole().isAdminOrOwner()) {
            throw AppException.forbidden("NOT_ADMIN", "Only admins or the owner can change roles");
        }
        if (req.role() == ParticipantRole.OWNER) {
            throw AppException.badRequest("CANNOT_ASSIGN_OWNER", "Owner cannot be transferred");
        }
        ConversationParticipant target = membershipOrThrow(roomId, targetUserId);
        if (target.getRole() == ParticipantRole.OWNER) {
            throw AppException.forbidden("CANNOT_DEMOTE_OWNER", "Owner cannot be demoted");
        }
        // Admins can only demote other admins to members. Only the owner can promote/demote freely.
        if (actor.getRole() == ParticipantRole.ADMIN) {
            if (target.getRole() == ParticipantRole.ADMIN && req.role() == ParticipantRole.MEMBER) {
                // allowed
            } else if (target.getRole() == ParticipantRole.MEMBER && req.role() == ParticipantRole.MEMBER) {
                // no-op (idempotent)
            } else {
                throw AppException.forbidden("ADMIN_SCOPE",
                        "Admins may only demote other admins; use the owner to promote members");
            }
        }
        if (target.getRole() == req.role()) return; // no-op
        target.setRole(req.role());
        participantRepository.save(target);
    }

    // -------- Bans --------

    @Transactional
    public void banMember(AppUserPrincipal me, UUID roomId, UUID targetUserId) {
        roomOrThrow(roomId);
        ConversationParticipant actor = membershipOrThrow(roomId, me.id());
        if (!actor.getRole().isAdminOrOwner()) {
            throw AppException.forbidden("NOT_ADMIN", "Only admins or the owner can ban members");
        }
        if (targetUserId.equals(me.id())) {
            throw AppException.badRequest("CANNOT_BAN_SELF", "Cannot ban yourself");
        }
        ConversationParticipant target = membershipOrThrow(roomId, targetUserId);
        if (target.getRole() == ParticipantRole.OWNER) {
            throw AppException.forbidden("CANNOT_BAN_OWNER", "Owner cannot be banned");
        }
        // Single transaction: drop participant + insert ban row (§2.4.8 atomicity).
        participantRepository.delete(target);
        banRepository.save(RoomBan.builder()
                .id(new RoomMembershipId(roomId, targetUserId))
                .bannedBy(me.id())
                .createdAt(Instant.now())
                .build());
    }

    @Transactional
    public void unbanUser(AppUserPrincipal me, UUID roomId, UUID targetUserId) {
        roomOrThrow(roomId);
        ConversationParticipant actor = membershipOrThrow(roomId, me.id());
        if (!actor.getRole().isAdminOrOwner()) {
            throw AppException.forbidden("NOT_ADMIN", "Only admins or the owner can manage bans");
        }
        RoomBan ban = banRepository.findByIdRoomIdAndIdUserId(roomId, targetUserId)
                .orElseThrow(() -> AppException.notFound("BAN_NOT_FOUND", "No ban recorded for that user"));
        banRepository.delete(ban);
    }

    @Transactional(readOnly = true)
    public List<BanResponse> listBans(AppUserPrincipal me, UUID roomId) {
        roomOrThrow(roomId);
        ConversationParticipant actor = membershipOrThrow(roomId, me.id());
        if (!actor.getRole().isAdminOrOwner()) {
            throw AppException.forbidden("NOT_ADMIN", "Only admins or the owner can view the ban list");
        }
        List<RoomBan> bans = banRepository.findByIdRoomId(roomId);
        if (bans.isEmpty()) return List.of();
        Set<UUID> userIds = bans.stream()
                .flatMap(b -> java.util.stream.Stream.of(b.userId(), b.getBannedBy()))
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, String> usernames = userRepository.findAllById(userIds).stream()
                .collect(Collectors.toMap(User::getId, User::getUsername));
        return bans.stream()
                .map(b -> new BanResponse(
                        b.userId(),
                        usernames.getOrDefault(b.userId(), "[deleted user]"),
                        b.getBannedBy(),
                        b.getBannedBy() == null ? null : usernames.getOrDefault(b.getBannedBy(), "[deleted user]"),
                        b.getCreatedAt()))
                .toList();
    }

    // -------- Invitations --------

    @Transactional
    public void inviteUser(AppUserPrincipal me, UUID roomId, InviteUserRequest req) {
        Room room = roomOrThrow(roomId);
        membershipOrThrow(roomId, me.id());
        if (room.getVisibility() != RoomVisibility.PRIVATE) {
            throw AppException.badRequest("NOT_PRIVATE", "Invitations only apply to private rooms");
        }
        User target = userRepository.findByUsername(req.username().trim())
                .filter(u -> u.getDeletedAt() == null)
                .orElseThrow(() -> AppException.notFound("USER_NOT_FOUND", "User not found"));
        if (target.getId().equals(me.id())) {
            throw AppException.badRequest("CANNOT_INVITE_SELF", "Cannot invite yourself");
        }
        if (banRepository.existsBan(roomId, target.getId())) {
            throw AppException.badRequest("USER_BANNED", "User is banned from this room");
        }
        if (participantRepository.existsMembership(roomId, target.getId())) {
            throw AppException.conflict("ALREADY_MEMBER", "User is already a member");
        }
        if (invitationRepository.existsInvitation(roomId, target.getId())) {
            return; // idempotent
        }
        invitationRepository.save(RoomInvitation.builder()
                .id(new RoomMembershipId(roomId, target.getId()))
                .invitedBy(me.id())
                .createdAt(Instant.now())
                .build());
    }

    @Transactional
    public void cancelInvitation(AppUserPrincipal me, UUID roomId, UUID targetUserId) {
        roomOrThrow(roomId);
        ConversationParticipant actor = membershipOrThrow(roomId, me.id());
        if (!actor.getRole().isAdminOrOwner()) {
            throw AppException.forbidden("NOT_ADMIN", "Only admins or the owner can cancel invitations");
        }
        invitationRepository.findByIdRoomIdAndIdUserId(roomId, targetUserId)
                .ifPresent(invitationRepository::delete);
    }

    @Transactional(readOnly = true)
    public List<InvitationResponse> listInvitations(AppUserPrincipal me, UUID roomId) {
        roomOrThrow(roomId);
        ConversationParticipant actor = membershipOrThrow(roomId, me.id());
        if (!actor.getRole().isAdminOrOwner()) {
            throw AppException.forbidden("NOT_ADMIN", "Only admins or the owner can view invitations");
        }
        List<RoomInvitation> invites = invitationRepository.findByIdRoomId(roomId);
        return toInvitationResponses(invites);
    }

    @Transactional(readOnly = true)
    public List<InvitationResponse> listMyInvitations(AppUserPrincipal me) {
        List<RoomInvitation> invites = invitationRepository.findByIdUserId(me.id());
        return toInvitationResponses(invites);
    }

    // -------- helpers --------

    private Room roomOrThrow(UUID roomId) {
        return roomRepository.findById(roomId)
                .orElseThrow(() -> AppException.notFound("ROOM_NOT_FOUND", "Room not found"));
    }

    private ConversationParticipant membershipOrThrow(UUID roomId, UUID userId) {
        return participantRepository.findByIdConversationIdAndIdUserId(roomId, userId)
                .orElseThrow(() -> AppException.forbidden("NOT_MEMBER", "Not a member of this room"));
    }

    private RoomResponse toResponse(Room room, Instant createdAt, ParticipantRole viewerRole, long memberCount) {
        return new RoomResponse(
                room.getConversationId(),
                room.getName(),
                room.getDescription(),
                room.getVisibility(),
                createdAt,
                room.getUpdatedAt(),
                memberCount,
                viewerRole);
    }

    private List<MemberResponse> loadMembers(UUID roomId) {
        List<ConversationParticipant> participants = participantRepository.findByIdConversationId(roomId);
        if (participants.isEmpty()) return List.of();
        Set<UUID> userIds = participants.stream().map(ConversationParticipant::userId).collect(Collectors.toSet());
        Map<UUID, String> usernames = userRepository.findAllById(userIds).stream()
                .collect(Collectors.toMap(User::getId, User::getUsername));
        return participants.stream()
                .map(p -> new MemberResponse(
                        p.userId(),
                        usernames.getOrDefault(p.userId(), "[deleted user]"),
                        p.getRole(),
                        p.getJoinedAt()))
                .sorted(Comparator.comparing(MemberResponse::username, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private List<InvitationResponse> toInvitationResponses(List<RoomInvitation> invites) {
        if (invites.isEmpty()) return List.of();
        Set<UUID> userIds = invites.stream()
                .flatMap(i -> java.util.stream.Stream.of(i.userId(), i.getInvitedBy()))
                .collect(Collectors.toSet());
        Set<UUID> roomIds = invites.stream().map(RoomInvitation::roomId).collect(Collectors.toSet());
        Map<UUID, String> usernames = userRepository.findAllById(userIds).stream()
                .collect(Collectors.toMap(User::getId, User::getUsername));
        Map<UUID, String> roomNames = roomRepository.findAllById(roomIds).stream()
                .collect(Collectors.toMap(Room::getConversationId, Room::getName));
        return invites.stream()
                .map(i -> new InvitationResponse(
                        i.roomId(),
                        roomNames.getOrDefault(i.roomId(), "[deleted room]"),
                        i.userId(),
                        usernames.getOrDefault(i.userId(), "[deleted user]"),
                        i.getInvitedBy(),
                        usernames.getOrDefault(i.getInvitedBy(), "[deleted user]"),
                        i.getCreatedAt()))
                .toList();
    }

    private int clampSize(int size) {
        if (size <= 0) return 20;
        return Math.min(size, 100);
    }
}
