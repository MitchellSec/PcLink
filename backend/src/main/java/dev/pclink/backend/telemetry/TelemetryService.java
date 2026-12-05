package dev.pclink.backend.telemetry;

import dev.pclink.backend.common.ApiException;
import dev.pclink.backend.common.ErrorCode;
import dev.pclink.backend.config.PcLinkProperties;
import dev.pclink.backend.device.DeviceService;
import dev.pclink.backend.device.Permission;
import dev.pclink.backend.ws.DevicePresence;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Telemetry history (PROTOCOL.md → Telemetry history, 0.5.0): keeps one sample per device every 5 minutes, serves the
 * newest one and the summaries for the charts, and deletes what is older than the retention period.
 */
@Service
public class TelemetryService {
    private static final Logger log = LoggerFactory.getLogger(TelemetryService.class);
    public static final Duration INTERVAL = Duration.ofMinutes(5);
    public static final int MAX_HOURS = 168;

    public record TelemetrySummary(Instant capturedAt, Double cpuUsagePercent, Double cpuTemperatureC,
                                   Double memoryUsagePercent, Double gpuUsagePercent, Double minDiskFreePercent) {
    }

    private final TelemetrySnapshotRepository snapshots;
    private final DeviceService devices;
    private final DevicePresence presence;
    private final PcLinkProperties properties;
    private final Clock clock;
    /** deviceId -> when its last sample was stored (Instant.MIN = nothing stored yet). */
    private final Map<UUID, Instant> lastStored = new ConcurrentHashMap<>();

    public TelemetryService(TelemetrySnapshotRepository snapshots, DeviceService devices, DevicePresence presence,
                            PcLinkProperties properties, Clock clock) {
        this.snapshots = snapshots;
        this.devices = devices;
        this.presence = presence;
        this.properties = properties;
        this.clock = clock;
    }

    /** Called for every sample a device sends; stores it when the previous stored one is at least 5 min old. */
    public boolean onSample(UUID deviceId, JsonNode sample, String json) {
        Instant now = clock.instant();
        boolean[] due = {false};
        lastStored.compute(deviceId, (id, last) -> {
            Instant previous = last != null ? last : snapshots.findFirstByDeviceIdOrderByCapturedAtDesc(id)
                    .map(TelemetrySnapshot::getCapturedAt).orElse(Instant.MIN);
            if (previous.equals(Instant.MIN) || !now.isBefore(previous.plus(INTERVAL))) {
                due[0] = true;
                return now;
            }
            return previous;
        });
        if (!due[0]) {
            return false;
        }
        try {
            snapshots.save(new TelemetrySnapshot(deviceId, now, number(sample.path("cpu").path("usagePercent")),
                    number(sample.path("cpu").path("temperatureC")), number(sample.path("memory").path("usagePercent")),
                    maxGpuUsage(sample.path("gpus")), minDiskFreePercent(sample.path("disks")), json));
            return true;
        } catch (RuntimeException e) {
            // A device removed a moment ago (FK) or a database hiccup: try again with the next sample.
            lastStored.remove(deviceId);
            log.debug("Telemetry snapshot not stored for {}: {}", deviceId, e.getMessage());
            return false;
        }
    }

    public void forget(UUID deviceId) {
        lastStored.remove(deviceId);
    }

    @Transactional(readOnly = true)
    public String latest(UUID userId, UUID deviceId) {
        authorize(userId, deviceId);
        return snapshots.findFirstByDeviceIdOrderByCapturedAtDesc(deviceId).map(TelemetrySnapshot::getData)
                .orElseThrow(() -> ApiException.notFound("Telemetry"));
    }

    @Transactional(readOnly = true)
    public List<TelemetrySummary> history(UUID userId, UUID deviceId, Integer hours) {
        int h = hours == null ? 24 : hours;
        if (h < 1 || h > MAX_HOURS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "hours must be 1.." + MAX_HOURS);
        }
        authorize(userId, deviceId);
        Instant from = clock.instant().minus(Duration.ofHours(h));
        return snapshots.findTop2016ByDeviceIdAndCapturedAtGreaterThanEqualOrderByCapturedAtAsc(deviceId, from)
                .stream().map(s -> new TelemetrySummary(s.getCapturedAt(), s.getCpuUsagePercent(),
                        s.getCpuTemperatureC(), s.getMemoryUsagePercent(), s.getGpuUsagePercent(),
                        s.getMinDiskFreePercent())).toList();
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 3_600_000)
    @Transactional
    public int purge() {
        int deleted = snapshots.deleteOlderThan(clock.instant().minus(properties.getRetention().getTelemetry()));
        if (deleted > 0) {
            log.info("Deleted {} telemetry snapshots past retention", deleted);
        }
        return deleted;
    }

    private void authorize(UUID userId, UUID deviceId) {
        devices.owned(userId, deviceId);
        if (!presence.userMay(userId, deviceId, Permission.MONITOR)) {
            throw new ApiException(ErrorCode.PERMISSION_DENIED, "MONITOR permission required");
        }
    }

    static Double number(JsonNode n) {
        return n != null && n.isNumber() && Double.isFinite(n.asDouble()) ? n.asDouble() : null;
    }

    static Double maxGpuUsage(JsonNode gpus) {
        Double max = null;
        if (gpus != null && gpus.isArray()) {
            for (JsonNode g : gpus) {
                Double u = number(g.path("usagePercent"));
                if (u != null && (max == null || u > max)) {
                    max = u;
                }
            }
        }
        return max;
    }

    /** Lowest free-space percentage over the disks that report both sizes; null when none does. */
    static Double minDiskFreePercent(JsonNode disks) {
        Double min = null;
        if (disks != null && disks.isArray()) {
            for (JsonNode d : disks) {
                Double total = number(d.path("totalBytes"));
                Double free = number(d.path("freeBytes"));
                if (total != null && free != null && total > 0) {
                    double pct = Math.max(0, Math.min(100, free * 100.0 / total));
                    if (min == null || pct < min) {
                        min = pct;
                    }
                }
            }
        }
        return min;
    }
}
