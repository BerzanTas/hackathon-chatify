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

    /**
     * Returns the distinct set of user ids that share at least one conversation
     * with the given user. Used to compute presence fan-out targets — anyone
     * the user could plausibly see (room members, DM counterparty) needs to
     * observe their state changes.
     */
    @Query("""
            SELECT DISTINCT p2.id.userId
            FROM ConversationParticipant p1, ConversationParticipant p2
            WHERE p1.id.conversationId = p2.id.conversationId
              AND p1.id.userId = :userId
              AND p2.id.userId <> :userId
            """)
    List<UUID> findObserversOf(@Param("userId") UUID userId);

    @Query("SELECT p.id.conversationId FROM ConversationParticipant p "
            + "WHERE p.id.userId = :userId AND p.role = com.chatify.conversation.ParticipantRole.OWNER")
    List<UUID> findOwnedConversationIdsByUserId(@Param("userId") UUID userId);
}
