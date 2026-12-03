package dev.pclink.backend.pairing;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PairingCodeRepository extends JpaRepository<PairingCode, UUID> {
    Optional<PairingCode> findByCode(String code);

    /** Row lock so two concurrent confirmations of one code cannot both create a device. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PairingCode p where p.code = :code")
    Optional<PairingCode> findByCodeForUpdate(@Param("code") String code);

    boolean existsByCode(String code);

    @Modifying
    @Query("delete from PairingCode p where p.createdAt < :cutoff")
    int deleteCreatedBefore(@Param("cutoff") Instant cutoff);
}
