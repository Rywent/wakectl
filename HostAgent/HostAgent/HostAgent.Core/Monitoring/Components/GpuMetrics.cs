namespace HostAgent.Core.Monitoring.Components;

public record GpuMetrics(
    string DeviceId,
    double? UsagePercent,
    long? VideoMemoryTotalBytes,
    long? VideoMemoryUsedBytes,
    long? CoreFrequencyHz, 
    long? MemoryFrequencyHz, 
    double? PowerWatts,
    int? FanSpeedRpm);