package com.chatify.room;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.room.dto.BanResponse;
import com.chatify.room.dto.CreateRoomRequest;
import com.chatify.room.dto.InvitationResponse;
import com.chatify.room.dto.InviteUserRequest;
import com.chatify.room.dto.MemberResponse;
import com.chatify.room.dto.RoleUpdateRequest;
import com.chatify.room.dto.RoomCatalogEntry;
import com.chatify.room.dto.RoomResponse;
import com.chatify.room.dto.UpdateRoomRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/rooms")
public class RoomController {

    private final RoomService roomService;

    public RoomController(RoomService roomService) {
        this.roomService = roomService;
    }

    @PostMapping
    public ResponseEntity<RoomResponse> create(@AuthenticationPrincipal AppUserPrincipal me,
                                               @Valid @RequestBody CreateRoomRequest req) {
        require(me);
        return ResponseEntity.status(HttpStatus.CREATED).body(roomService.createRoom(me, req));
    }

    @GetMapping("/public")
    public ResponseEntity<List<RoomCatalogEntry>> publicCatalog(@AuthenticationPrincipal AppUserPrincipal me,
                                                                @RequestParam(required = false) String q,
                                                                @RequestParam(defaultValue = "0") int page,
                                                                @RequestParam(defaultValue = "20") int size) {
        require(me);
        return ResponseEntity.ok(roomService.publicCatalog(q, page, size));
    }

    @GetMapping("/{id}")
    public ResponseEntity<RoomResponse> get(@AuthenticationPrincipal AppUserPrincipal me,
                                            @PathVariable UUID id) {
        require(me);
        return ResponseEntity.ok(roomService.getRoom(me, id));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<RoomResponse> update(@AuthenticationPrincipal AppUserPrincipal me,
                                               @PathVariable UUID id,
                                               @Valid @RequestBody UpdateRoomRequest req) {
        require(me);
        return ResponseEntity.ok(roomService.updateRoom(me, id, req));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AppUserPrincipal me,
                                       @PathVariable UUID id) {
        require(me);
        roomService.deleteRoom(me, id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/join")
    public ResponseEntity<RoomResponse> join(@AuthenticationPrincipal AppUserPrincipal me,
                                             @PathVariable UUID id) {
        require(me);
        return ResponseEntity.ok(roomService.join(me, id));
    }

    @PostMapping("/{id}/leave")
    public ResponseEntity<Void> leave(@AuthenticationPrincipal AppUserPrincipal me,
                                      @PathVariable UUID id) {
        require(me);
        roomService.leave(me, id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/members")
    public ResponseEntity<List<MemberResponse>> members(@AuthenticationPrincipal AppUserPrincipal me,
                                                        @PathVariable UUID id) {
        require(me);
        return ResponseEntity.ok(roomService.listMembers(me, id));
    }

    @PutMapping("/{id}/members/{userId}/role")
    public ResponseEntity<Void> setRole(@AuthenticationPrincipal AppUserPrincipal me,
                                        @PathVariable UUID id,
                                        @PathVariable UUID userId,
                                        @Valid @RequestBody RoleUpdateRequest req) {
        require(me);
        roomService.setRole(me, id, userId, req);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}/members/{userId}")
    public ResponseEntity<Void> ban(@AuthenticationPrincipal AppUserPrincipal me,
                                    @PathVariable UUID id,
                                    @PathVariable UUID userId) {
        require(me);
        roomService.banMember(me, id, userId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/bans")
    public ResponseEntity<List<BanResponse>> bans(@AuthenticationPrincipal AppUserPrincipal me,
                                                  @PathVariable UUID id) {
        require(me);
        return ResponseEntity.ok(roomService.listBans(me, id));
    }

    @DeleteMapping("/{id}/bans/{userId}")
    public ResponseEntity<Void> unban(@AuthenticationPrincipal AppUserPrincipal me,
                                      @PathVariable UUID id,
                                      @PathVariable UUID userId) {
        require(me);
        roomService.unbanUser(me, id, userId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/invitations")
    public ResponseEntity<Void> invite(@AuthenticationPrincipal AppUserPrincipal me,
                                       @PathVariable UUID id,
                                       @Valid @RequestBody InviteUserRequest req) {
        require(me);
        roomService.inviteUser(me, id, req);
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    @GetMapping("/{id}/invitations")
    public ResponseEntity<List<InvitationResponse>> invitations(@AuthenticationPrincipal AppUserPrincipal me,
                                                                @PathVariable UUID id) {
        require(me);
        return ResponseEntity.ok(roomService.listInvitations(me, id));
    }

    @DeleteMapping("/{id}/invitations/{userId}")
    public ResponseEntity<Void> cancelInvitation(@AuthenticationPrincipal AppUserPrincipal me,
                                                 @PathVariable UUID id,
                                                 @PathVariable UUID userId) {
        require(me);
        roomService.cancelInvitation(me, id, userId);
        return ResponseEntity.noContent().build();
    }

    private void require(AppUserPrincipal me) {
        if (me == null) throw AppException.unauthorized("UNAUTHORIZED", "Authentication required");
    }
}
