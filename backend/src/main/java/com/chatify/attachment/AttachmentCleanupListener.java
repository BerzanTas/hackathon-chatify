package com.chatify.attachment;

import com.chatify.room.RoomDeletedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Unlinks attachment blobs from the FS once the room-delete transaction
 * has committed. Spec §2.4.6: room deletion must wipe associated files.
 */
@Component
public class AttachmentCleanupListener {

    private static final Logger log = LoggerFactory.getLogger(AttachmentCleanupListener.class);

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onRoomDeleted(RoomDeletedEvent event) {
        for (String stored : event.storedPaths()) {
            try {
                Path p = Path.of(stored);
                Files.deleteIfExists(p);
            } catch (Exception ex) {
                log.warn("Failed to delete attachment file {}: {}", stored, ex.getMessage());
            }
        }
    }
}
