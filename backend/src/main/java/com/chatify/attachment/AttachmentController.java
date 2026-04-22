package com.chatify.attachment;

import com.chatify.auth.security.AppUserPrincipal;
import com.chatify.common.AppException;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/attachments")
public class AttachmentController {

    private final AttachmentService attachmentService;

    public AttachmentController(AttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    @GetMapping("/{id}")
    public ResponseEntity<FileSystemResource> download(@AuthenticationPrincipal AppUserPrincipal me,
                                                       @PathVariable UUID id) {
        if (me == null) throw AppException.unauthorized("UNAUTHORIZED", "Authentication required");
        return attachmentService.download(me, id);
    }
}
