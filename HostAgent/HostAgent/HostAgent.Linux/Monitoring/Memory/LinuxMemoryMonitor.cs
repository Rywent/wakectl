using HostAgent.Core.Monitoring.Memory;
using HostAgent.Linux.Utils;

namespace HostAgent.Linux.Monitoring.Memory;

public sealed class LinuxMemoryMonitor : IMemoryMonitor
{
    public async Task<MemoryMetrics> GetMetricsAsync(CancellationToken cancellationToken)
    {
        var lines = await File.ReadAllLinesAsync(LinuxMemInfo.Path, cancellationToken);
        return ParseSnapshot(lines, DateTimeOffset.UtcNow);
    }

    private static MemoryMetrics ParseSnapshot(string[] lines, DateTimeOffset timestamp)
    {
        var totalBytes = LinuxMemInfo.ParseBytes(lines, "MemTotal")
            ?? throw new InvalidDataException($"MemTotal is missing or invalid in {LinuxMemInfo.Path}.");

        var availableBytes = LinuxMemInfo.ParseBytes(lines, "MemAvailable")
            ?? throw new InvalidDataException($"MemAvailable is missing or invalid in {LinuxMemInfo.Path}.");

        if (totalBytes <= 0 || availableBytes > totalBytes)
            throw new InvalidDataException($"Memory totals reported by {LinuxMemInfo.Path} are inconsistent.");

        var swapTotalBytes = LinuxMemInfo.ParseBytes(lines, "SwapTotal");
        var swapFreeBytes = LinuxMemInfo.ParseBytes(lines, "SwapFree");
        long? swapUsedBytes = null;

        if (swapTotalBytes is long swapTotal && swapFreeBytes is long swapFree && swapFree <= swapTotal)
            swapUsedBytes = swapTotal - swapFree;

        return new MemoryMetrics(
            Timestamp: timestamp,
            TotalBytes: totalBytes,
            UsedBytes: totalBytes - availableBytes,
            AvailableBytes: availableBytes,
            SwapTotalBytes: swapTotalBytes,
            SwapUsedBytes: swapUsedBytes);
    }
}
