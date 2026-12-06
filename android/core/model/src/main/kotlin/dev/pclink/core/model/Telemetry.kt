package dev.pclink.core.model

import kotlinx.serialization.Serializable

/** Live sample (WS `telemetry.sample`) and REST `telemetry/latest` snapshot share this shape. Nulls mean "Unavailable". */
@Serializable
data class TelemetrySample(
    val deviceId: String,
    val ts: String? = null,
    val cpu: CpuInfo? = null,
    val gpus: List<GpuInfo> = emptyList(),
    val memory: MemoryInfo? = null,
    val disks: List<DiskInfo> = emptyList(),
    val network: List<NetworkInfo> = emptyList(),
    val system: SystemInfo? = null,
)

@Serializable
data class CpuInfo(
    val name: String? = null,
    val vendor: String? = null,
    val cores: Int? = null,
    val threads: Int? = null,
    val clockMhz: Double? = null,
    val usagePercent: Double? = null,
    val perCore: List<Double?> = emptyList(),
    val temperatureC: Double? = null,
    /** "SENSOR" (CPU die) or "ACPI" (board thermal zone); null with no reading. */
    val temperatureSource: String? = null,
)

@Serializable
data class GpuInfo(
    val name: String? = null,
    val vendor: String? = null,
    val kind: String? = null,
    val usagePercent: Double? = null,
    val dedicatedMemoryBytes: Long? = null,
    val sharedMemoryBytes: Long? = null,
    val dedicatedUsedBytes: Long? = null,
    val temperatureC: Double? = null,
    val clockMhz: Double? = null,
)

@Serializable
data class MemoryModule(val capacityBytes: Long? = null, val speedMhz: Int? = null, val manufacturer: String? = null)

@Serializable
data class MemoryInfo(
    val totalBytes: Long? = null,
    val usedBytes: Long? = null,
    val availableBytes: Long? = null,
    val usagePercent: Double? = null,
    val speedMhz: Int? = null,
    val modules: List<MemoryModule> = emptyList(),
)

@Serializable
data class DiskInfo(
    val name: String? = null,
    val label: String? = null,
    val mediaType: String? = null,
    val totalBytes: Long? = null,
    val freeBytes: Long? = null,
    val readBytesPerSec: Long? = null,
    val writeBytesPerSec: Long? = null,
    val temperatureC: Double? = null,
    val health: String? = null,
)

@Serializable
data class NetworkInfo(
    val name: String? = null,
    val ipv4: List<String> = emptyList(),
    val up: Boolean? = null,
    val linkSpeedMbps: Long? = null,
    val rxBytesPerSec: Long? = null,
    val txBytesPerSec: Long? = null,
)

@Serializable
data class BatteryInfo(val present: Boolean? = null, val chargePercent: Int? = null, val charging: Boolean? = null)

@Serializable
data class SystemInfo(
    val hostname: String? = null,
    val osVersion: String? = null,
    val uptimeSeconds: Long? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val motherboard: String? = null,
    val bios: String? = null,
    val battery: BatteryInfo? = null,
)

/** One stored point of `GET /devices/{id}/telemetry/history` (every 5 min; nulls mean the PC did not report it). */
@Serializable
data class TelemetrySummary(
    val capturedAt: String,
    val cpuUsagePercent: Double? = null,
    val cpuTemperatureC: Double? = null,
    val memoryUsagePercent: Double? = null,
    val gpuUsagePercent: Double? = null,
    val minDiskFreePercent: Double? = null,
)
