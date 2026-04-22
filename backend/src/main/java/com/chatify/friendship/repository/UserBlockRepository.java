package com.chatify.friendship.repository;

import com.chatify.friendship.entity.UserBlock;
import com.chatify.friendship.entity.UserBlockId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface UserBlockRepository extends JpaRepository<UserBlock, UserBlockId> {

    @Query("""
            SELECT COUNT(b) > 0 FROM UserBlock b
            WHERE (b.id.blockerId = :a AND b.id.blockedId = :b)
               OR (b.id.blockerId = :b AND b.id.blockedId = :a)
            """)
    boolean existsBetween(@Param("a") UUID a, @Param("b") UUID b);

    List<UserBlock> findByIdBlockerId(UUID blockerId);
}
