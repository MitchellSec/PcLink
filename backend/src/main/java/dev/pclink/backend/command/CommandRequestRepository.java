package dev.pclink.backend.command;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CommandRequestRepository extends JpaRepository<CommandRequest, UUID> {
    Optional<CommandRequest> findByIdAndUserIdAndDeviceId(UUID id, UUID userId, UUID deviceId);

    boolean existsByUserIdAndNonce(UUID userId, String nonce);

    List<CommandRequest> findByStatusInAndExpiresAtBefore(Collection<CommandStatus> statuses, Instant now);
}
