package com.chatify.friendship;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.friendship.dto.FriendRequestBody;
import com.chatify.friendship.dto.FriendshipResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/friendships")
public class FriendshipController {

    private final FriendshipService service;

    public FriendshipController(FriendshipService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<FriendshipResponse> send(@AuthenticationPrincipal AppUserPrincipal me,
                                                   @Valid @RequestBody FriendRequestBody body) {
        require(me);
        return ResponseEntity.status(HttpStatus.CREATED).body(service.sendRequest(me, body));
    }

    @PostMapping("/{userId}/accept")
    public ResponseEntity<FriendshipResponse> accept(@AuthenticationPrincipal AppUserPrincipal me,
                                                     @PathVariable UUID userId) {
        require(me);
        return ResponseEntity.ok(service.accept(me, userId));
    }

    @DeleteMapping("/{userId}")
    public ResponseEntity<Void> remove(@AuthenticationPrincipal AppUserPrincipal me,
                                       @PathVariable UUID userId) {
        require(me);
        service.remove(me, userId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping
    public ResponseEntity<List<FriendshipResponse>> listAccepted(@AuthenticationPrincipal AppUserPrincipal me) {
        require(me);
        return ResponseEntity.ok(service.listAccepted(me));
    }

    @GetMapping("/pending")
    public ResponseEntity<List<FriendshipResponse>> listIncoming(@AuthenticationPrincipal AppUserPrincipal me) {
        require(me);
        return ResponseEntity.ok(service.listIncomingPending(me));
    }

    @GetMapping("/outgoing")
    public ResponseEntity<List<FriendshipResponse>> listOutgoing(@AuthenticationPrincipal AppUserPrincipal me) {
        require(me);
        return ResponseEntity.ok(service.listOutgoingPending(me));
    }

    private void require(AppUserPrincipal me) {
        if (me == null) throw AppException.unauthorized("UNAUTHORIZED", "Authentication required");
    }
}
