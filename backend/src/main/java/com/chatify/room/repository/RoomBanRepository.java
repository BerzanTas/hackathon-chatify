package com.chatify.room.repository;

import com.chatify.room.entity.RoomBan;
import com.chatify.room.entity.RoomMembershipId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface RoomBanRepository extends JpaRepository<RoomBan, RoomMembershipId> {

    List<RoomBan> findByIdRoomId(UUID roomId);

    Optional<RoomBan> findByIdRoomIdAndIdUserId(UUID roomId, UUID userId);

    @Query("SELECT COUNT(b) > 0 FROM RoomBan b WHERE b.id.roomId = :roomId AND b.id.userId = :userId")
    boolean existsBan(@Param("roomId") UUID roomId, @Param("userId") UUID userId);
}
