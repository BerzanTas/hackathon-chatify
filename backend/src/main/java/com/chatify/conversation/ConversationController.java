package com.chatify.conversation;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.conversation.dto.ConversationView;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping
public class ConversationController {

    private final ConversationService conversationService;

    public ConversationController(ConversationService conversationService) {
        this.conversationService = conversationService;
    }

    @GetMapping("/conversations/{conversationId}")
    public ResponseEntity<ConversationView> get(@AuthenticationPrincipal AppUserPrincipal me,
                                                @PathVariable UUID conversationId) {
        require(me);
        return ResponseEntity.ok(conversationService.getView(me, conversationId));
    }

    @PostMapping("/dm/{username}")
    public ResponseEntity<ConversationView> resolveOrCreateDm(@AuthenticationPrincipal AppUserPrincipal me,
                                                              @PathVariable String username) {
        require(me);
        return ResponseEntity.ok(conversationService.resolveOrCreateDm(me, username));
    }

    private void require(AppUserPrincipal me) {
        if (me == null) throw AppException.unauthorized("UNAUTHORIZED", "Authentication required");
    }
}
