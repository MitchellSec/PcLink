package dev.pclink.backend.auth;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserSessionRepository extends JpaRepository<UserSession, UUID> {
    List<UserSession> findByUserIdAndRevokedAtIsNullOrderByLastUsedAtDesc(UUID userId);

    Optional<UserSession> findByIdAndUserId(UUID id, UUID userId);

    @Query("select case when count(s) > 0 then true else false end from UserSession s "
            + "where s.id = :id and s.userId = :userId and s.revokedAt is null")
    boolean isActive(@Param("id") UUID id, @Param("userId") UUID userId);

    @Modifying
    @Query("delete from UserSession s where s.revokedAt is not null and s.revokedAt < :cutoff")
    int deleteRevokedBefore(@Param("cutoff") Instant cutoff);
}
