package dev.pclink.backend.ws;

import dev.pclink.backend.device.DevicePermissionRepository;
import dev.pclink.backend.device.DeviceRepository;
import dev.pclink.backend.device.Permission;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Database side of WebSocket presence and authorization checks. */
@Service
public class DevicePresence {
    private final DeviceRepository devices;
    private final DevicePermissionRepository permissions;
    private final Clock clock;

    public DevicePresence(DeviceRepository devices, DevicePermissionRepository permissions, Clock clock) {
        this.devices = devices;
        this.permissions = permissions;
        this.clock = clock;
    }

    /** Stamps last-seen; returns it, or empty when the device no longer exists. */
    @Transactional
    public Optional<Instant> markSeen(UUID deviceId) {
        Instant now = clock.instant();
        return devices.findById(deviceId).map(d -> {
            d.setLastSeenAt(now);
            return now;
        });
    }

    /** Owner of the device who also holds {@code permission} on it. */
    @Transactional(readOnly = true)
    public boolean userMay(UUID userId, UUID deviceId, Permission permission) {
        return devices.findByIdAndOwnerId(deviceId, userId).isPresent()
                && permissions.existsByDeviceIdAndUserIdAndPermission(deviceId, userId, permission);
    }
}
