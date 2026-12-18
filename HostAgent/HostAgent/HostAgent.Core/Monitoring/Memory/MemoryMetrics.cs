namespace HostAgent.Core.Monitoring.Memory;

public record MemoryMetrics(
    DateTimeOffset Timestamp,
    long TotalBytes,
    long UsedBytes,
    long AvailableBytes,
    long? SwapTotalBytes,
    long? SwapUsedBytes);
