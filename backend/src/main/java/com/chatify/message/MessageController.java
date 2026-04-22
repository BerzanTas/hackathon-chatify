package com.chatify.message;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import com.chatify.message.dto.EditMessageRequest;
import com.chatify.message.dto.MarkReadResponse;
import com.chatify.message.dto.MessageResponse;
import com.chatify.message.dto.SendMessageRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping
public class MessageController {

    private final MessageService messageService;

    public MessageController(MessageService messageService) {
        this.messageService = messageService;
    }

    @PostMapping(path = "/conversations/{conversationId}/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<MessageResponse> send(@AuthenticationPrincipal AppUserPrincipal me,
                                                @PathVariable UUID conversationId,
                                                @Valid @RequestBody SendMessageRequest req) {
        require(me);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(messageService.sendMessage(me, conversationId, req));
    }

    @PostMapping(path = "/conversations/{conversationId}/messages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<MessageResponse> sendWithAttachments(@AuthenticationPrincipal AppUserPrincipal me,
                                                               @PathVariable UUID conversationId,
                                                               @RequestParam(required = false) String content,
                                                               @RequestParam(required = false) UUID replyToId,
                                                               @RequestParam(required = false) String comment,
                                                               @RequestParam("file") List<MultipartFile> files) {
        require(me);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(messageService.sendMessageWithAttachments(me, conversationId, content, replyToId, files, comment));
    }

    @GetMapping("/conversations/{conversationId}/messages")
    public ResponseEntity<List<MessageResponse>> history(@AuthenticationPrincipal AppUserPrincipal me,
                                                         @PathVariable UUID conversationId,
                                                         @RequestParam(required = false) UUID before,
                                                         @RequestParam(required = false) UUID since,
                                                         @RequestParam(defaultValue = "50") int size) {
        require(me);
        if (before != null && since != null) {
            throw com.chatify.common.AppException.badRequest("CURSOR_CONFLICT",
                    "Pass either `before` or `since`, not both");
        }
        if (since != null) {
            return ResponseEntity.ok(messageService.loadSince(me, conversationId, since, size));
        }
        return ResponseEntity.ok(messageService.loadHistory(me, conversationId, before, size));
    }

    @PostMapping("/conversations/{conversationId}/read")
    public ResponseEntity<MarkReadResponse> markRead(@AuthenticationPrincipal AppUserPrincipal me,
                                                     @PathVariable UUID conversationId,
                                                     @RequestBody(required = false) Map<String, UUID> body) {
        require(me);
        UUID messageId = body == null ? null : body.get("messageId");
        return ResponseEntity.ok(messageService.markRead(me, conversationId, messageId));
    }

    @PatchMapping("/messages/{messageId}")
    public ResponseEntity<MessageResponse> edit(@AuthenticationPrincipal AppUserPrincipal me,
                                                @PathVariable UUID messageId,
                                                @Valid @RequestBody EditMessageRequest req) {
        require(me);
        return ResponseEntity.ok(messageService.editMessage(me, messageId, req));
    }

    @DeleteMapping("/messages/{messageId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AppUserPrincipal me,
                                       @PathVariable UUID messageId) {
        require(me);
        messageService.deleteMessage(me, messageId);
        return ResponseEntity.noContent().build();
    }

    private void require(AppUserPrincipal me) {
        if (me == null) throw AppException.unauthorized("UNAUTHORIZED", "Authentication required");
    }
}
