package com.chatify.friendship.repository;

import com.chatify.friendship.FriendshipStatus;
import com.chatify.friendship.entity.Friendship;
import com.chatify.friendship.entity.FriendshipId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface FriendshipRepository extends JpaRepository<Friendship, FriendshipId> {

    /**
     * Direction-insensitive lookup: returns a row if one exists with (a,b) or (b,a).
     */
    @Query("""
            SELECT f FROM Friendship f
            WHERE (f.id.requesterId = :a AND f.id.addresseeId = :b)
               OR (f.id.requesterId = :b AND f.id.addresseeId = :a)
            """)
    Optional<Friendship> findBetween(@Param("a") UUID a, @Param("b") UUID b);

    @Query("""
            SELECT f FROM Friendship f
            WHERE (f.id.requesterId = :userId OR f.id.addresseeId = :userId)
              AND f.status = :status
            """)
    List<Friendship> findByUserAndStatus(@Param("userId") UUID userId,
                                         @Param("status") FriendshipStatus status);

    @Query("""
            SELECT f FROM Friendship f
            WHERE f.id.addresseeId = :userId AND f.status = :status
            """)
    List<Friendship> findIncoming(@Param("userId") UUID userId,
                                  @Param("status") FriendshipStatus status);

    @Query("""
            SELECT f FROM Friendship f
            WHERE f.id.requesterId = :userId AND f.status = :status
            """)
    List<Friendship> findOutgoing(@Param("userId") UUID userId,
                                  @Param("status") FriendshipStatus status);

    /**
     * Returns userIds that are in an accepted friendship with the given user,
     * from either direction. Used by presence to extend the observer set.
     */
    @Query("""
            SELECT CASE WHEN f.id.requesterId = :userId THEN f.id.addresseeId ELSE f.id.requesterId END
            FROM Friendship f
            WHERE (f.id.requesterId = :userId OR f.id.addresseeId = :userId)
              AND f.status = com.chatify.friendship.FriendshipStatus.ACCEPTED
            """)
    List<UUID> findAcceptedFriendIds(@Param("userId") UUID userId);

    @Modifying
    @Query("""
            DELETE FROM Friendship f
            WHERE (f.id.requesterId = :a AND f.id.addresseeId = :b)
               OR (f.id.requesterId = :b AND f.id.addresseeId = :a)
            """)
    int deleteBetween(@Param("a") UUID a, @Param("b") UUID b);
}
