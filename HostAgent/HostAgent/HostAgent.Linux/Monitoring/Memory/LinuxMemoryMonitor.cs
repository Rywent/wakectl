using System.Globalization;
using HostAgent.Core.Monitoring.Memory;

namespace HostAgent.Linux.Monitoring.Memory;

public sealed class LinuxMemoryMonitor : IMemoryMonitor
{
    private const string StatisticsPath = "/proc/meminfo";
    private const int BytesPerKibibyte = 1024;

    public async Task<MemoryMetrics> GetMetricsAsync(CancellationToken cancellationToken)
    {
        var lines = await File.ReadAllLinesAsync(StatisticsPath, cancellationToken);
        return ParseSnapshot(lines, DateTimeOffset.UtcNow);
    }

    private static MemoryMetrics ParseSnapshot(string[] lines, DateTimeOffset timestamp)
    {
        var totalBytes = ParseBytes(lines, "MemTotal")
            ?? throw new InvalidDataException($"MemTotal is missing or invalid in {StatisticsPath}.");

        var availableBytes = ParseBytes(lines, "MemAvailable")
            ?? throw new InvalidDataException($"MemAvailable is missing or invalid in {StatisticsPath}.");

        if (totalBytes <= 0 || availableBytes > totalBytes)
            throw new InvalidDataException($"Memory totals reported by {StatisticsPath} are inconsistent.");

        var swapTotalBytes = ParseBytes(lines, "SwapTotal");
        var swapFreeBytes = ParseBytes(lines, "SwapFree");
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

    private static long? ParseBytes(string[] lines, string key)
    {
        var prefix = key + ":";
        var line = Array.Find(lines, value => value.StartsWith(prefix, StringComparison.Ordinal));

        if (line is null)
            return null;

        var parts = line[prefix.Length..].Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);

        if (parts.Length != 2 || parts[1] != "kB" ||
            !long.TryParse(parts[0], NumberStyles.None, CultureInfo.InvariantCulture, out var kilobytes))
            return null;

        return checked(kilobytes * BytesPerKibibyte);
    }
}
