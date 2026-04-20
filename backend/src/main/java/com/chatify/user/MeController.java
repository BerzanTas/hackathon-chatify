package com.chatify.user;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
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

    public MeController(RoomService roomService) {
        this.roomService = roomService;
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

    private void require(AppUserPrincipal me) {
        if (me == null) throw AppException.unauthorized("UNAUTHORIZED", "Authentication required");
    }
}
