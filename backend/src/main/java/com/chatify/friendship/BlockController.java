package com.chatify.friendship;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.friendship.dto.BlockResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/blocks")
public class BlockController {

    private final FriendshipService service;

    public BlockController(FriendshipService service) {
        this.service = service;
    }

    @PostMapping("/{userId}")
    public ResponseEntity<BlockResponse> block(@AuthenticationPrincipal AppUserPrincipal me,
                                               @PathVariable UUID userId) {
        require(me);
        return ResponseEntity.status(HttpStatus.CREATED).body(service.block(me, userId));
    }

    @DeleteMapping("/{userId}")
    public ResponseEntity<Void> unblock(@AuthenticationPrincipal AppUserPrincipal me,
                                        @PathVariable UUID userId) {
        require(me);
        service.unblock(me, userId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping
    public ResponseEntity<List<BlockResponse>> list(@AuthenticationPrincipal AppUserPrincipal me) {
        require(me);
        return ResponseEntity.ok(service.listBlocks(me));
    }

    private void require(AppUserPrincipal me) {
        if (me == null) throw AppException.unauthorized("UNAUTHORIZED", "Authentication required");
    }
}
