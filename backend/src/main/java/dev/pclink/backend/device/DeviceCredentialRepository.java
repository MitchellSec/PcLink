package dev.pclink.backend.device;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeviceCredentialRepository extends JpaRepository<DeviceCredential, UUID> {
    Optional<DeviceCredential> findFirstByDeviceIdAndRevokedAtIsNullOrderByCreatedAtDesc(UUID deviceId);

    boolean existsByDeviceIdAndRevokedAtIsNull(UUID deviceId);
}
