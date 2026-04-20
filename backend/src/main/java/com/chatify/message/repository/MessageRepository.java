package com.chatify.message.repository;

import com.chatify.message.entity.Message;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface MessageRepository extends JpaRepository<Message, UUID> {

    /** Newest page of messages for a conversation. */
    @Query("""
            SELECT m FROM Message m
            WHERE m.conversationId = :cid
            ORDER BY m.createdAt DESC, m.id DESC
            """)
    List<Message> findNewest(@Param("cid") UUID conversationId, Pageable pageable);

    /**
     * Keyset pagination: messages strictly older than (beforeCreatedAt, beforeId).
     * Split from findNewest because Postgres cannot infer the type of a
     * `:param IS NULL` bind value with nothing else to constrain it.
     */
    @Query("""
            SELECT m FROM Message m
            WHERE m.conversationId = :cid
              AND (m.createdAt < :beforeCreatedAt
                   OR (m.createdAt = :beforeCreatedAt AND m.id < :beforeId))
            ORDER BY m.createdAt DESC, m.id DESC
            """)
    List<Message> findBefore(@Param("cid") UUID conversationId,
                             @Param("beforeCreatedAt") Instant beforeCreatedAt,
                             @Param("beforeId") UUID beforeId,
                             Pageable pageable);

    /** Count messages that are unread by the viewer when they have never read this conversation. */
    @Query("""
            SELECT COUNT(m) FROM Message m
            WHERE m.conversationId = :cid
              AND m.deletedAt IS NULL
              AND (m.senderId IS NULL OR m.senderId <> :viewerId)
            """)
    long countUnreadTotal(@Param("cid") UUID conversationId, @Param("viewerId") UUID viewerId);

    /** Count messages strictly newer than the viewer's last_read cursor. */
    @Query("""
            SELECT COUNT(m) FROM Message m
            WHERE m.conversationId = :cid
              AND m.deletedAt IS NULL
              AND (m.senderId IS NULL OR m.senderId <> :viewerId)
              AND (m.createdAt > :cursorCreatedAt
                   OR (m.createdAt = :cursorCreatedAt AND m.id <> :cursorId))
            """)
    long countUnreadAfter(@Param("cid") UUID conversationId,
                          @Param("viewerId") UUID viewerId,
                          @Param("cursorCreatedAt") Instant cursorCreatedAt,
                          @Param("cursorId") UUID cursorId);

    /**
     * Forward-direction keyset: messages strictly newer than (sinceCreatedAt, sinceId),
     * ordered oldest-to-newest. Used by WebSocket reconnect catch-up.
     */
    @Query("""
            SELECT m FROM Message m
            WHERE m.conversationId = :cid
              AND (m.createdAt > :sinceCreatedAt
                   OR (m.createdAt = :sinceCreatedAt AND m.id > :sinceId))
            ORDER BY m.createdAt ASC, m.id ASC
            """)
    List<Message> findAfter(@Param("cid") UUID conversationId,
                            @Param("sinceCreatedAt") Instant sinceCreatedAt,
                            @Param("sinceId") UUID sinceId,
                            Pageable pageable);

    /** Most recent non-deleted message. */
    @Query("""
            SELECT m FROM Message m
            WHERE m.conversationId = :cid
              AND m.deletedAt IS NULL
            ORDER BY m.createdAt DESC, m.id DESC
            """)
    List<Message> findLatest(@Param("cid") UUID conversationId, Pageable pageable);
}
