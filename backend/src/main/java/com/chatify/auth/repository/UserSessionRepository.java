package com.chatify.auth.repository;

import com.chatify.auth.entity.UserSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserSessionRepository extends JpaRepository<UserSession, UUID> {

    Optional<UserSession> findByRefreshTokenHash(String refreshTokenHash);

    List<UserSession> findAllByUserIdAndExpiresAtAfterOrderByLastSeenAtDesc(UUID userId, Instant now);

    @Modifying
    @Query("DELETE FROM UserSession s WHERE s.userId = :userId")
    int deleteAllByUserId(@Param("userId") UUID userId);
}
