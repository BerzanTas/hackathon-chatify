package com.chatify.room.repository;

import com.chatify.room.entity.RoomInvitation;
import com.chatify.room.entity.RoomMembershipId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface RoomInvitationRepository extends JpaRepository<RoomInvitation, RoomMembershipId> {

    List<RoomInvitation> findByIdRoomId(UUID roomId);

    List<RoomInvitation> findByIdUserId(UUID userId);

    Optional<RoomInvitation> findByIdRoomIdAndIdUserId(UUID roomId, UUID userId);

    @Query("SELECT COUNT(i) > 0 FROM RoomInvitation i WHERE i.id.roomId = :roomId AND i.id.userId = :userId")
    boolean existsInvitation(@Param("roomId") UUID roomId, @Param("userId") UUID userId);
}
