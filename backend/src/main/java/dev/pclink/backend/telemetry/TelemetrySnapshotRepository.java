package dev.pclink.backend.telemetry;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TelemetrySnapshotRepository extends JpaRepository<TelemetrySnapshot, UUID> {
    Optional<TelemetrySnapshot> findFirstByDeviceIdOrderByCapturedAtDesc(UUID deviceId);

    List<TelemetrySnapshot> findTop2016ByDeviceIdAndCapturedAtGreaterThanEqualOrderByCapturedAtAsc(UUID deviceId,
                                                                                                  Instant from);

    @Modifying
    @Query("delete from TelemetrySnapshot t where t.capturedAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
