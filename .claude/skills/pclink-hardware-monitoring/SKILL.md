---
name: pclink-hardware-monitoring
description: Rules for real hardware telemetry on Windows in PC Link (CPU, GPU, RAM, disks, network, system, sensors via perf counters, WMI and LibreHardwareMonitor). Use when touching windows/PCLink.Hardware or telemetry DTOs.
---
# Hardware monitoring
- Sources: PerformanceCounter/PDH (CPU total & per core, GPU Engine utilization, disk bytes/s), WMI (Win32_Processor, Win32_VideoController, Win32_PhysicalMemory, MSFT_PhysicalDisk, Win32_BaseBoard, Win32_BIOS, Win32_Battery), GlobalMemoryStatusEx, NetworkInterface, DriveInfo.
- LibreHardwareMonitorLib (MPL-2.0) for temperatures/clocks, only in the elevated agent; handle failure gracefully.
- Unavailable → null. Never estimate or fake.
- Adaptive sampling: 2 s with subscribers, 60 s idle; static info (models, BIOS) cached for the process lifetime.
- Budget: < 1 % CPU on a Core i5 at 2 s sampling; measure and record.
## Validation
Unit tests on mappers with recorded fixtures; manual comparison against Task Manager recorded in PROGRESS.md.
