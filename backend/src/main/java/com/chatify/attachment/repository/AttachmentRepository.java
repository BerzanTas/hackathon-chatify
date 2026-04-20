package com.chatify.attachment.repository;

import com.chatify.attachment.entity.Attachment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface AttachmentRepository extends JpaRepository<Attachment, UUID> {

    List<Attachment> findByMessageId(UUID messageId);

    List<Attachment> findByMessageIdIn(Collection<UUID> messageIds);

    /**
     * Collects stored_path values for every attachment that will disappear
     * when the conversation is cascade-deleted. Callers capture this list
     * before the cascade so the physical files can be unlinked after commit.
     */
    @Query("""
            SELECT a.storedPath FROM Attachment a
            WHERE a.messageId IN (
                SELECT m.id FROM Message m WHERE m.conversationId = :conversationId
            )
            """)
    List<String> findStoredPathsByConversationId(@Param("conversationId") UUID conversationId);

    @Query("SELECT a.id FROM Attachment a WHERE a.id IN :ids")
    List<UUID> findExistingIds(@Param("ids") Collection<UUID> ids);
}
