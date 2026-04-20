package com.chatify.conversation.repository;

import com.chatify.conversation.entity.ConversationParticipant;
import com.chatify.conversation.entity.ConversationParticipantId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ConversationParticipantRepository
        extends JpaRepository<ConversationParticipant, ConversationParticipantId> {

    List<ConversationParticipant> findByIdConversationId(UUID conversationId);

    List<ConversationParticipant> findByIdUserId(UUID userId);

    Optional<ConversationParticipant> findByIdConversationIdAndIdUserId(UUID conversationId, UUID userId);

    long countByIdConversationId(UUID conversationId);

    @Query("SELECT COUNT(p) > 0 FROM ConversationParticipant p WHERE p.id.conversationId = :conversationId AND p.id.userId = :userId")
    boolean existsMembership(@Param("conversationId") UUID conversationId, @Param("userId") UUID userId);
}
