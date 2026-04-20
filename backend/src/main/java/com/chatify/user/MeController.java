package com.chatify.user;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.conversation.ConversationService;
import com.chatify.conversation.dto.ConversationSummary;
import com.chatify.room.RoomService;
import com.chatify.room.dto.InvitationResponse;
import com.chatify.room.dto.RoomResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/users/me")
public class MeController {

    private final RoomService roomService;
    private final ConversationService conversationService;

    public MeController(RoomService roomService, ConversationService conversationService) {
        this.roomService = roomService;
        this.conversationService = conversationService;
    }

    @GetMapping("/rooms")
    public ResponseEntity<List<RoomResponse>> rooms(@AuthenticationPrincipal AppUserPrincipal me) {
        require(me);
        return ResponseEntity.ok(roomService.listMyRooms(me));
    }

    @GetMapping("/invitations")
    public ResponseEntity<List<InvitationResponse>> invitations(@AuthenticationPrincipal AppUserPrincipal me) {
        require(me);
        return ResponseEntity.ok(roomService.listMyInvitations(me));
    }

    @GetMapping("/conversations")
    public ResponseEntity<List<ConversationSummary>> conversations(@AuthenticationPrincipal AppUserPrincipal me) {
        require(me);
        return ResponseEntity.ok(conversationService.listMyConversations(me));
    }

    private void require(AppUserPrincipal me) {
        if (me == null) throw AppException.unauthorized("UNAUTHORIZED", "Authentication required");
    }
}
