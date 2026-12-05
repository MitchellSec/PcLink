package dev.pclink.backend.telemetry;

import dev.pclink.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One stored telemetry sample (at most one per device every 5 minutes); the summary columns feed the charts. */
@Entity
@Table(name = "telemetry_snapshots")
public class TelemetrySnapshot extends BaseEntity {
    @Column(name = "device_id", nullable = false)
    private UUID deviceId;
    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;
    @Column(name = "cpu_usage_percent")
    private Double cpuUsagePercent;
    @Column(name = "cpu_temperature_c")
    private Double cpuTemperatureC;
    @Column(name = "memory_usage_percent")
    private Double memoryUsagePercent;
    @Column(name = "gpu_usage_percent")
    private Double gpuUsagePercent;
    @Column(name = "min_disk_free_percent")
    private Double minDiskFreePercent;
    @Column(nullable = false)
    private String data;

    protected TelemetrySnapshot() {
    }

    public TelemetrySnapshot(UUID deviceId, Instant capturedAt, Double cpuUsagePercent, Double cpuTemperatureC,
                             Double memoryUsagePercent, Double gpuUsagePercent, Double minDiskFreePercent,
                             String data) {
        this.deviceId = deviceId;
        this.capturedAt = capturedAt;
        this.cpuUsagePercent = cpuUsagePercent;
        this.cpuTemperatureC = cpuTemperatureC;
        this.memoryUsagePercent = memoryUsagePercent;
        this.gpuUsagePercent = gpuUsagePercent;
        this.minDiskFreePercent = minDiskFreePercent;
        this.data = data;
    }

    public UUID getDeviceId() { return deviceId; }
    public Instant getCapturedAt() { return capturedAt; }
    public Double getCpuUsagePercent() { return cpuUsagePercent; }
    public Double getCpuTemperatureC() { return cpuTemperatureC; }
    public Double getMemoryUsagePercent() { return memoryUsagePercent; }
    public Double getGpuUsagePercent() { return gpuUsagePercent; }
    public Double getMinDiskFreePercent() { return minDiskFreePercent; }
    public String getData() { return data; }
}
