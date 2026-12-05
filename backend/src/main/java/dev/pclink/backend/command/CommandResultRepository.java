package dev.pclink.backend.command;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CommandResultRepository extends JpaRepository<CommandResult, UUID> {
    Optional<CommandResult> findByCommandId(UUID commandId);
}
