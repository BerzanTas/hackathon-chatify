package com.chatify.user;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.conversation.repository.ConversationParticipantRepository;
import com.chatify.room.RoomService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class UserService {

    private final UserRepository userRepository;
    private final RoomService roomService;
    private final ConversationParticipantRepository participantRepository;

    public UserService(UserRepository userRepository,
                       RoomService roomService,
                       ConversationParticipantRepository participantRepository) {
        this.userRepository = userRepository;
        this.roomService = roomService;
        this.participantRepository = participantRepository;
    }

    // §2.1.5 Account Removal. Hard-delete is the intended path: every FK to
    // users(id) is either ON DELETE CASCADE (sessions, participants, bans,
    // invitations, friendships, user_blocks, dm pairs) or ON DELETE SET NULL
    // (messages.sender_id — by V4 design, messages survive as "[deleted user]").
    // The DB can't unlink attachment files on disk when owned rooms die, so we
    // route owned-room deletion through RoomService.deleteRoom, which captures
    // stored paths and publishes RoomDeletedEvent (AFTER_COMMIT listener unlinks).
    @Transactional
    public void deleteMyAccount(AppUserPrincipal me) {
        List<UUID> ownedRoomIds = participantRepository.findOwnedConversationIdsByUserId(me.id());
        for (UUID roomId : ownedRoomIds) {
            roomService.deleteRoom(me, roomId);
        }
        userRepository.deleteById(me.id());
    }
}
