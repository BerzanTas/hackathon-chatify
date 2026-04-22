package com.chatify.room.repository;

import com.chatify.room.dto.RoomCatalogEntry;
import com.chatify.room.entity.Room;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface RoomRepository extends JpaRepository<Room, UUID> {

    Optional<Room> findByName(String name);

    boolean existsByName(String name);

    @Query("""
            SELECT new com.chatify.room.dto.RoomCatalogEntry(
                r.conversationId,
                r.name,
                r.description,
                (SELECT COUNT(p) FROM ConversationParticipant p WHERE p.id.conversationId = r.conversationId)
            )
            FROM Room r
            WHERE r.visibility = com.chatify.room.RoomVisibility.PUBLIC
            ORDER BY r.name ASC
            """)
    List<RoomCatalogEntry> findPublicCatalog(Pageable pageable);

    @Query("""
            SELECT new com.chatify.room.dto.RoomCatalogEntry(
                r.conversationId,
                r.name,
                r.description,
                (SELECT COUNT(p) FROM ConversationParticipant p WHERE p.id.conversationId = r.conversationId)
            )
            FROM Room r
            WHERE r.visibility = com.chatify.room.RoomVisibility.PUBLIC
              AND (LOWER(CAST(r.name AS string)) LIKE LOWER(CONCAT('%', :q, '%'))
                   OR LOWER(COALESCE(r.description, '')) LIKE LOWER(CONCAT('%', :q, '%')))
            ORDER BY r.name ASC
            """)
    List<RoomCatalogEntry> searchPublicCatalog(@Param("q") String q, Pageable pageable);
}
