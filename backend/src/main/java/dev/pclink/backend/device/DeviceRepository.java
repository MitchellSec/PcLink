package dev.pclink.backend.device;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeviceRepository extends JpaRepository<Device, UUID> {
    List<Device> findByOwnerIdOrderByPairedAtAsc(UUID ownerId);

    Optional<Device> findByIdAndOwnerId(UUID id, UUID ownerId);
}
