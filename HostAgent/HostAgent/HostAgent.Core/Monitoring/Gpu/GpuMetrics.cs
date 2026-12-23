namespace HostAgent.Core.Monitoring.Gpu;

public record GpuMetrics(
    DateTimeOffset Timestamp,
    string DeviceId,
    double? UsagePercent,
    long? VideoMemoryTotalBytes,
    long? VideoMemoryUsedBytes,
    long? CoreFrequencyHz,
    long? MemoryFrequencyHz,
    double? PowerWatts,
    int? FanSpeedRpm,
    double? BusiestEngineUsagePercent = null);
