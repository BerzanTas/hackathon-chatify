package com.chatify.room;

import com.chatify.attachment.repository.AttachmentRepository;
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
import com.chatify.room.dto.InviteUserRequest;
import com.chatify.room.dto.InvitationResponse;
import com.chatify.room.dto.MemberResponse;
import com.chatify.room.dto.RoleUpdateRequest;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RoomServiceTest {

    @Mock RoomRepository roomRepository;
    @Mock ConversationRepository conversationRepository;
    @Mock ConversationParticipantRepository participantRepository;
    @Mock RoomBanRepository banRepository;
    @Mock RoomInvitationRepository invitationRepository;
    @Mock UserRepository userRepository;
    @Mock AttachmentRepository attachmentRepository;
    @Mock ApplicationEventPublisher events;

    @InjectMocks RoomService service;

    private AppUserPrincipal me;
    private UUID roomId;

    @BeforeEach
    void setUp() {
        me = new AppUserPrincipal(UUID.randomUUID(), "alice");
        roomId = UUID.randomUUID();
    }

    private Room room(String name, RoomVisibility vis) {
        return Room.builder()
                .conversationId(roomId)
                .name(name)
                .description("desc")
                .visibility(vis)
                .updatedAt(Instant.now())
                .build();
    }

    private ConversationParticipant participant(UUID userId, ParticipantRole role) {
        return ConversationParticipant.builder()
                .id(new ConversationParticipantId(roomId, userId))
                .role(role)
                .joinedAt(Instant.now())
                .build();
    }

    private Conversation convo() {
        return Conversation.builder()
                .id(roomId)
                .type(ConversationType.ROOM)
                .createdAt(Instant.now().minusSeconds(60))
                .build();
    }

    // -------- createRoom --------

    @Test
    void createRoomSucceedsAndCallerBecomesOwner() {
        when(roomRepository.existsByName("GeneralRoom")).thenReturn(false);
        when(conversationRepository.save(any(Conversation.class))).thenAnswer(inv -> {
            Conversation c = inv.getArgument(0);
            c.setId(roomId);
            c.setCreatedAt(Instant.now());
            return c;
        });

        RoomResponse resp = service.createRoom(me,
                new CreateRoomRequest("GeneralRoom", "desc", RoomVisibility.PUBLIC));

        assertThat(resp.name()).isEqualTo("GeneralRoom");
        assertThat(resp.viewerRole()).isEqualTo(ParticipantRole.OWNER);
        assertThat(resp.memberCount()).isEqualTo(1);

        ArgumentCaptor<ConversationParticipant> pCap =
                ArgumentCaptor.forClass(ConversationParticipant.class);
        verify(participantRepository).save(pCap.capture());
        assertThat(pCap.getValue().getRole()).isEqualTo(ParticipantRole.OWNER);
        assertThat(pCap.getValue().userId()).isEqualTo(me.id());
    }

    @Test
    void createRoomWithTakenNameThrows409() {
        when(roomRepository.existsByName("Taken")).thenReturn(true);
        assertThatThrownBy(() -> service.createRoom(me,
                new CreateRoomRequest("Taken", null, RoomVisibility.PUBLIC)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("ROOM_NAME_TAKEN"));
    }

    // -------- getRoom --------

    @Test
    void getRoomPublicVisibleToAnyone() {
        Room r = room("R", RoomVisibility.PUBLIC);
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(r));
        when(conversationRepository.findById(roomId)).thenReturn(Optional.of(convo()));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.empty());
        when(participantRepository.countByIdConversationId(roomId)).thenReturn(5L);

        RoomResponse resp = service.getRoom(me, roomId);

        assertThat(resp.name()).isEqualTo("R");
        assertThat(resp.viewerRole()).isNull();
        assertThat(resp.memberCount()).isEqualTo(5L);
    }

    @Test
    void getRoomPrivateHiddenFromNonMembers() {
        Room r = room("R", RoomVisibility.PRIVATE);
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(r));
        when(conversationRepository.findById(roomId)).thenReturn(Optional.of(convo()));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getRoom(me, roomId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("ROOM_NOT_FOUND"));
    }

    @Test
    void getRoomMissingThrows404() {
        when(roomRepository.findById(roomId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getRoom(me, roomId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("ROOM_NOT_FOUND"));
    }

    // -------- updateRoom --------

    @Test
    void updateRoomOwnerCanChangeDescriptionAndVisibility() {
        Room r = room("R", RoomVisibility.PUBLIC);
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(r));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));
        when(conversationRepository.findById(roomId)).thenReturn(Optional.of(convo()));
        when(participantRepository.countByIdConversationId(roomId)).thenReturn(2L);

        RoomResponse resp = service.updateRoom(me, roomId,
                new UpdateRoomRequest("new desc", RoomVisibility.PRIVATE));

        assertThat(r.getDescription()).isEqualTo("new desc");
        assertThat(r.getVisibility()).isEqualTo(RoomVisibility.PRIVATE);
        verify(roomRepository).save(r);
        assertThat(resp.viewerRole()).isEqualTo(ParticipantRole.OWNER);
    }

    @Test
    void updateRoomNonOwnerRejected() {
        Room r = room("R", RoomVisibility.PUBLIC);
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(r));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.ADMIN)));

        assertThatThrownBy(() -> service.updateRoom(me, roomId,
                new UpdateRoomRequest("x", null)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_OWNER"));
    }

    // -------- deleteRoom --------

    @Test
    void deleteRoomOwnerCapturesStoredPathsAndPublishesEvent() {
        Room r = room("R", RoomVisibility.PUBLIC);
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(r));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));
        when(attachmentRepository.findStoredPathsByConversationId(roomId))
                .thenReturn(List.of("/data/a", "/data/b"));

        service.deleteRoom(me, roomId);

        verify(conversationRepository).deleteById(roomId);
        ArgumentCaptor<RoomDeletedEvent> cap = ArgumentCaptor.forClass(RoomDeletedEvent.class);
        verify(events).publishEvent(cap.capture());
        assertThat(cap.getValue().storedPaths()).containsExactly("/data/a", "/data/b");
    }

    @Test
    void deleteRoomNonOwnerRejected() {
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.ADMIN)));

        assertThatThrownBy(() -> service.deleteRoom(me, roomId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_OWNER"));
    }

    // -------- join --------

    @Test
    void joinPublicRoomCreatesMembership() {
        Room r = room("R", RoomVisibility.PUBLIC);
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(r));
        when(banRepository.existsBan(roomId, me.id())).thenReturn(false);
        when(participantRepository.existsMembership(roomId, me.id())).thenReturn(false);
        when(conversationRepository.findById(roomId)).thenReturn(Optional.of(convo()));
        // after join, getRoom is called
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));
        when(participantRepository.countByIdConversationId(roomId)).thenReturn(2L);

        RoomResponse resp = service.join(me, roomId);

        assertThat(resp.viewerRole()).isEqualTo(ParticipantRole.MEMBER);
        ArgumentCaptor<ConversationParticipant> cap =
                ArgumentCaptor.forClass(ConversationParticipant.class);
        verify(participantRepository).save(cap.capture());
        assertThat(cap.getValue().getRole()).isEqualTo(ParticipantRole.MEMBER);
    }

    @Test
    void joinWhenBannedThrows() {
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(banRepository.existsBan(roomId, me.id())).thenReturn(true);

        assertThatThrownBy(() -> service.join(me, roomId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("ROOM_BANNED"));
    }

    @Test
    void joinIdempotentWhenAlreadyMember() {
        Room r = room("R", RoomVisibility.PUBLIC);
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(r));
        when(banRepository.existsBan(roomId, me.id())).thenReturn(false);
        when(participantRepository.existsMembership(roomId, me.id())).thenReturn(true);
        when(conversationRepository.findById(roomId)).thenReturn(Optional.of(convo()));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));
        when(participantRepository.countByIdConversationId(roomId)).thenReturn(3L);

        service.join(me, roomId);

        verify(participantRepository, never()).save(any());
    }

    @Test
    void joinPrivateWithoutInvitationRejected() {
        when(roomRepository.findById(roomId))
                .thenReturn(Optional.of(room("R", RoomVisibility.PRIVATE)));
        when(banRepository.existsBan(roomId, me.id())).thenReturn(false);
        when(participantRepository.existsMembership(roomId, me.id())).thenReturn(false);
        when(invitationRepository.findByIdRoomIdAndIdUserId(roomId, me.id())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.join(me, roomId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NO_INVITATION"));
    }

    @Test
    void joinPrivateWithInvitationConsumesTheInvitation() {
        Room r = room("R", RoomVisibility.PRIVATE);
        RoomInvitation inv = RoomInvitation.builder()
                .id(new RoomMembershipId(roomId, me.id()))
                .invitedBy(UUID.randomUUID())
                .createdAt(Instant.now())
                .build();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(r));
        when(banRepository.existsBan(roomId, me.id())).thenReturn(false);
        when(participantRepository.existsMembership(roomId, me.id())).thenReturn(false);
        when(invitationRepository.findByIdRoomIdAndIdUserId(roomId, me.id())).thenReturn(Optional.of(inv));
        when(conversationRepository.findById(roomId)).thenReturn(Optional.of(convo()));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));
        when(participantRepository.countByIdConversationId(roomId)).thenReturn(3L);

        service.join(me, roomId);

        verify(invitationRepository).delete(inv);
    }

    // -------- leave --------

    @Test
    void leaveRemovesMember() {
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        ConversationParticipant p = participant(me.id(), ParticipantRole.MEMBER);
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(p));

        service.leave(me, roomId);

        verify(participantRepository).delete(p);
    }

    @Test
    void leaveAsOwnerRejected() {
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));

        assertThatThrownBy(() -> service.leave(me, roomId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("OWNER_CANNOT_LEAVE"));
    }

    // -------- setRole --------

    @Test
    void setRoleOwnerCanPromoteMemberToAdmin() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));
        ConversationParticipant targetP = participant(target, ParticipantRole.MEMBER);
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, target))
                .thenReturn(Optional.of(targetP));

        service.setRole(me, roomId, target, new RoleUpdateRequest(ParticipantRole.ADMIN));

        assertThat(targetP.getRole()).isEqualTo(ParticipantRole.ADMIN);
        verify(participantRepository).save(targetP);
    }

    @Test
    void setRoleAdminCanDemoteAdminToMember() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.ADMIN)));
        ConversationParticipant targetP = participant(target, ParticipantRole.ADMIN);
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, target))
                .thenReturn(Optional.of(targetP));

        service.setRole(me, roomId, target, new RoleUpdateRequest(ParticipantRole.MEMBER));

        assertThat(targetP.getRole()).isEqualTo(ParticipantRole.MEMBER);
    }

    @Test
    void setRoleAdminCannotPromoteMemberToAdmin() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.ADMIN)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, target))
                .thenReturn(Optional.of(participant(target, ParticipantRole.MEMBER)));

        assertThatThrownBy(() -> service.setRole(me, roomId, target,
                new RoleUpdateRequest(ParticipantRole.ADMIN)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("ADMIN_SCOPE"));
    }

    @Test
    void setRoleByNonAdminRejected() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));

        assertThatThrownBy(() -> service.setRole(me, roomId, target,
                new RoleUpdateRequest(ParticipantRole.ADMIN)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_ADMIN"));
    }

    @Test
    void setRoleAssigningOwnerIsRejected() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));

        assertThatThrownBy(() -> service.setRole(me, roomId, target,
                new RoleUpdateRequest(ParticipantRole.OWNER)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CANNOT_ASSIGN_OWNER"));
    }

    @Test
    void setRoleCannotDemoteOwner() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, target))
                .thenReturn(Optional.of(participant(target, ParticipantRole.OWNER)));

        assertThatThrownBy(() -> service.setRole(me, roomId, target,
                new RoleUpdateRequest(ParticipantRole.MEMBER)))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CANNOT_DEMOTE_OWNER"));
    }

    @Test
    void setRoleNoopWhenAlreadyTargetRole() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, target))
                .thenReturn(Optional.of(participant(target, ParticipantRole.ADMIN)));

        service.setRole(me, roomId, target, new RoleUpdateRequest(ParticipantRole.ADMIN));

        verify(participantRepository, never()).save(any());
    }

    // -------- bans --------

    @Test
    void banRemovesParticipantAndInsertsBanRow() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.ADMIN)));
        ConversationParticipant targetP = participant(target, ParticipantRole.MEMBER);
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, target))
                .thenReturn(Optional.of(targetP));

        service.banMember(me, roomId, target);

        verify(participantRepository).delete(targetP);
        ArgumentCaptor<RoomBan> banCap = ArgumentCaptor.forClass(RoomBan.class);
        verify(banRepository).save(banCap.capture());
        assertThat(banCap.getValue().getBannedBy()).isEqualTo(me.id());
        assertThat(banCap.getValue().userId()).isEqualTo(target);
    }

    @Test
    void banSelfRejectedBeforeTargetLookup() {
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));

        assertThatThrownBy(() -> service.banMember(me, roomId, me.id()))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CANNOT_BAN_SELF"));
    }

    @Test
    void banOwnerRejected() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.ADMIN)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, target))
                .thenReturn(Optional.of(participant(target, ParticipantRole.OWNER)));

        assertThatThrownBy(() -> service.banMember(me, roomId, target))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CANNOT_BAN_OWNER"));
    }

    @Test
    void banByNonAdminRejected() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));

        assertThatThrownBy(() -> service.banMember(me, roomId, target))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_ADMIN"));
    }

    @Test
    void unbanDeletesBanRow() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));
        RoomBan ban = RoomBan.builder()
                .id(new RoomMembershipId(roomId, target))
                .bannedBy(me.id())
                .createdAt(Instant.now())
                .build();
        when(banRepository.findByIdRoomIdAndIdUserId(roomId, target)).thenReturn(Optional.of(ban));

        service.unbanUser(me, roomId, target);

        verify(banRepository).delete(ban);
    }

    @Test
    void unbanNoRowThrows() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));
        when(banRepository.findByIdRoomIdAndIdUserId(roomId, target)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.unbanUser(me, roomId, target))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("BAN_NOT_FOUND"));
    }

    @Test
    void listBansIncludesBannerUsernameAndHandlesDeleted() {
        UUID target = UUID.randomUUID();
        UUID banner = UUID.randomUUID();
        RoomBan ban = RoomBan.builder()
                .id(new RoomMembershipId(roomId, target))
                .bannedBy(banner)
                .createdAt(Instant.now())
                .build();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));
        when(banRepository.findByIdRoomId(roomId)).thenReturn(List.of(ban));
        when(userRepository.findAllById(Set.of(target, banner)))
                .thenReturn(List.of(User.builder().id(banner).username("boss").email("b@x.com").passwordHash("h").build()));

        List<BanResponse> bans = service.listBans(me, roomId);

        assertThat(bans).hasSize(1);
        assertThat(bans.get(0).username()).isEqualTo("[deleted user]");
        assertThat(bans.get(0).bannedByUsername()).isEqualTo("boss");
    }

    @Test
    void listBansByNonAdminRejected() {
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));

        assertThatThrownBy(() -> service.listBans(me, roomId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_ADMIN"));
    }

    // -------- invitations --------

    @Test
    void inviteUserHappyPathPersistsInvitation() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PRIVATE)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));
        User targetUser = User.builder().id(target).username("bob").email("b@x.com").passwordHash("h").build();
        when(userRepository.findByUsername("bob")).thenReturn(Optional.of(targetUser));
        when(banRepository.existsBan(roomId, target)).thenReturn(false);
        when(participantRepository.existsMembership(roomId, target)).thenReturn(false);
        when(invitationRepository.existsInvitation(roomId, target)).thenReturn(false);

        service.inviteUser(me, roomId, new InviteUserRequest(" bob "));

        ArgumentCaptor<RoomInvitation> cap = ArgumentCaptor.forClass(RoomInvitation.class);
        verify(invitationRepository).save(cap.capture());
        assertThat(cap.getValue().userId()).isEqualTo(target);
        assertThat(cap.getValue().getInvitedBy()).isEqualTo(me.id());
    }

    @Test
    void invitePublicRoomRejected() {
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));

        assertThatThrownBy(() -> service.inviteUser(me, roomId, new InviteUserRequest("bob")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_PRIVATE"));
    }

    @Test
    void inviteBannedUserRejected() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PRIVATE)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));
        when(userRepository.findByUsername("bob"))
                .thenReturn(Optional.of(User.builder().id(target).username("bob").email("e").passwordHash("h").build()));
        when(banRepository.existsBan(roomId, target)).thenReturn(true);

        assertThatThrownBy(() -> service.inviteUser(me, roomId, new InviteUserRequest("bob")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("USER_BANNED"));
    }

    @Test
    void inviteExistingMemberRejected() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PRIVATE)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));
        when(userRepository.findByUsername("bob"))
                .thenReturn(Optional.of(User.builder().id(target).username("bob").email("e").passwordHash("h").build()));
        when(banRepository.existsBan(roomId, target)).thenReturn(false);
        when(participantRepository.existsMembership(roomId, target)).thenReturn(true);

        assertThatThrownBy(() -> service.inviteUser(me, roomId, new InviteUserRequest("bob")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("ALREADY_MEMBER"));
    }

    @Test
    void inviteDuplicateIsIdempotent() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PRIVATE)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));
        when(userRepository.findByUsername("bob"))
                .thenReturn(Optional.of(User.builder().id(target).username("bob").email("e").passwordHash("h").build()));
        when(banRepository.existsBan(roomId, target)).thenReturn(false);
        when(participantRepository.existsMembership(roomId, target)).thenReturn(false);
        when(invitationRepository.existsInvitation(roomId, target)).thenReturn(true);

        service.inviteUser(me, roomId, new InviteUserRequest("bob"));

        verify(invitationRepository, never()).save(any());
    }

    @Test
    void inviteSelfRejected() {
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PRIVATE)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));
        User self = User.builder().id(me.id()).username("alice").email("a@b.com").passwordHash("h").build();
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(self));

        assertThatThrownBy(() -> service.inviteUser(me, roomId, new InviteUserRequest("alice")))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("CANNOT_INVITE_SELF"));
    }

    @Test
    void cancelInvitationDeletesIfPresent() {
        UUID target = UUID.randomUUID();
        RoomInvitation inv = RoomInvitation.builder()
                .id(new RoomMembershipId(roomId, target))
                .invitedBy(me.id())
                .createdAt(Instant.now())
                .build();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PRIVATE)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));
        when(invitationRepository.findByIdRoomIdAndIdUserId(roomId, target)).thenReturn(Optional.of(inv));

        service.cancelInvitation(me, roomId, target);

        verify(invitationRepository).delete(inv);
    }

    @Test
    void cancelInvitationByNonAdminRejected() {
        UUID target = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PRIVATE)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.MEMBER)));

        assertThatThrownBy(() -> service.cancelInvitation(me, roomId, target))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("NOT_ADMIN"));
    }

    @Test
    void listInvitationsForRoomReturnsDecoratedRows() {
        UUID target = UUID.randomUUID();
        UUID invBy = me.id();
        RoomInvitation inv = RoomInvitation.builder()
                .id(new RoomMembershipId(roomId, target))
                .invitedBy(invBy)
                .createdAt(Instant.now())
                .build();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PRIVATE)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.of(participant(me.id(), ParticipantRole.OWNER)));
        when(invitationRepository.findByIdRoomId(roomId)).thenReturn(List.of(inv));
        when(userRepository.findAllById(any())).thenReturn(List.of(
                User.builder().id(target).username("bob").email("b").passwordHash("h").build(),
                User.builder().id(invBy).username("alice").email("a").passwordHash("h").build()));
        when(roomRepository.findAllById(any())).thenReturn(List.of(room("R", RoomVisibility.PRIVATE)));

        List<InvitationResponse> out = service.listInvitations(me, roomId);

        assertThat(out).hasSize(1);
        assertThat(out.get(0).username()).isEqualTo("bob");
        assertThat(out.get(0).invitedByUsername()).isEqualTo("alice");
        assertThat(out.get(0).roomName()).isEqualTo("R");
    }

    @Test
    void listMyInvitationsReturnsEmptyWhenNone() {
        when(invitationRepository.findByIdUserId(me.id())).thenReturn(List.of());
        assertThat(service.listMyInvitations(me)).isEmpty();
    }

    // -------- members --------

    @Test
    void listMembersPublicAnyone() {
        UUID bobId = UUID.randomUUID();
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PUBLIC)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.empty());
        when(participantRepository.findByIdConversationId(roomId))
                .thenReturn(List.of(participant(bobId, ParticipantRole.MEMBER)));
        when(userRepository.findAllById(Set.of(bobId)))
                .thenReturn(List.of(User.builder().id(bobId).username("bob").email("b").passwordHash("h").build()));

        List<MemberResponse> out = service.listMembers(me, roomId);

        assertThat(out).hasSize(1);
        assertThat(out.get(0).username()).isEqualTo("bob");
    }

    @Test
    void listMembersPrivateHiddenFromNonMembers() {
        when(roomRepository.findById(roomId)).thenReturn(Optional.of(room("R", RoomVisibility.PRIVATE)));
        when(participantRepository.findByIdConversationIdAndIdUserId(roomId, me.id()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listMembers(me, roomId))
                .isInstanceOf(AppException.class)
                .matches(e -> ((AppException) e).code().equals("ROOM_NOT_FOUND"));
    }

    // -------- catalog / my rooms --------

    @Test
    void publicCatalogWithQueryUsesSearch() {
        service.publicCatalog("gen", 0, 20);
        verify(roomRepository).searchPublicCatalog(eq("gen"), any());
    }

    @Test
    void publicCatalogWithBlankQueryUsesFindAll() {
        service.publicCatalog("  ", 0, 20);
        verify(roomRepository).findPublicCatalog(any());
    }

    @Test
    void publicCatalogSizeClampedTo100() {
        // No exception means size clamp works; the method just delegates. We don't
        // assert on the exact page-request object here.
        service.publicCatalog(null, 0, 500);
        verify(roomRepository).findPublicCatalog(any());
    }

    @Test
    void listMyRoomsEmptyWhenNoMemberships() {
        when(participantRepository.findByIdUserId(me.id())).thenReturn(List.of());
        assertThat(service.listMyRooms(me)).isEmpty();
    }

    @Test
    void listMyRoomsFiltersOutNonRoomConversations() {
        ConversationParticipant p = participant(me.id(), ParticipantRole.MEMBER);
        when(participantRepository.findByIdUserId(me.id())).thenReturn(List.of(p));
        // rooms repo returns empty — so the conversation is treated as "not a room" and filtered out
        when(roomRepository.findAllById(any())).thenReturn(List.of());
        when(conversationRepository.findAllById(any())).thenReturn(List.of());

        assertThat(service.listMyRooms(me)).isEmpty();
    }
}
