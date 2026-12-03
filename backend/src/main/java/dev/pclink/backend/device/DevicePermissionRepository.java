package dev.pclink.backend.device;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DevicePermissionRepository extends JpaRepository<DevicePermission, UUID> {
    List<DevicePermission> findByDeviceIdAndUserId(UUID deviceId, UUID userId);

    List<DevicePermission> findByDeviceId(UUID deviceId);

    boolean existsByDeviceIdAndUserIdAndPermission(UUID deviceId, UUID userId, Permission permission);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from DevicePermission p where p.deviceId = :deviceId and p.userId = :userId")
    int deleteByDeviceIdAndUserId(@Param("deviceId") UUID deviceId, @Param("userId") UUID userId);
}
