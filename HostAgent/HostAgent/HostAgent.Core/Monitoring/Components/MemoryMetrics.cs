namespace HostAgent.Core.Monitoring.Components;

public record MemoryMetrics(
    long TotalBytes,
    long UsedBytes,
    long AvailableBytes,
    long? SwapTotalBytes,
    long? SwapUsedBytes);