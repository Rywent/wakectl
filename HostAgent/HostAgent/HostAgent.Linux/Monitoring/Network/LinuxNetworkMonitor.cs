using System.Diagnostics;
using System.Globalization;
using HostAgent.Core.Monitoring.Network;
using HostAgent.Core.Monitoring.Network.Components;

namespace HostAgent.Linux.Monitoring.Network;

public sealed class LinuxNetworkMonitor : INetworkMonitor
{
    private const string StatisticsPath = "/proc/net/dev";
    private const string NetworkClassPath = "/sys/class/net";
    private const string VirtualDevicesPath = "/sys/devices/virtual/";
    private static readonly TimeSpan SampleInterval = TimeSpan.FromMilliseconds(500);

    public async Task<NetworkMetrics> GetMetricsAsync(CancellationToken cancellationToken)
    {
        var firstSampleTime = Stopwatch.GetTimestamp();
        var firstLines = await File.ReadAllLinesAsync(StatisticsPath, cancellationToken);

        await Task.Delay(SampleInterval, cancellationToken);

        var elapsedSeconds = Stopwatch.GetElapsedTime(firstSampleTime).TotalSeconds;
        var secondLines = await File.ReadAllLinesAsync(StatisticsPath, cancellationToken);
        var timestamp = DateTimeOffset.UtcNow;

        var first = ParseSnapshot(firstLines, cancellationToken)
            .ToDictionary(metrics => metrics.InterfaceId, StringComparer.Ordinal);
        var interfaces = new List<NetworkInterfaceMetrics>();

        foreach (var current in ParseSnapshot(secondLines, cancellationToken))
        {
            first.TryGetValue(current.InterfaceId, out var previous);
            interfaces.Add(current with
            {
                ReceivedBytesPerSecond = CalculateRate(previous?.TotalReceivedBytes, current.TotalReceivedBytes, elapsedSeconds),
                SentBytesPerSecond = CalculateRate(previous?.TotalSentBytes, current.TotalSentBytes, elapsedSeconds),
                IsVirtual = ReadIsVirtual(current.InterfaceId)
            });
        }

        return new NetworkMetrics(timestamp, interfaces);
    }

    private static bool? ReadIsVirtual(string interfaceId)
    {
        var path = Path.Combine(NetworkClassPath, interfaceId);
        try
        {
            var target = Directory.ResolveLinkTarget(path, returnFinalTarget: true);
            if (target is null || !target.Exists)
                return null;

            if (target.FullName.StartsWith(VirtualDevicesPath, StringComparison.Ordinal))
                return true;

            return Directory.Exists(Path.Combine(target.FullName, "device")) ? false : null;
        }
        catch (Exception exception) when (exception is IOException or UnauthorizedAccessException)
        {
            return null;
        }
    }

    private static IEnumerable<NetworkInterfaceMetrics> ParseSnapshot(
        string[] lines, CancellationToken cancellationToken)
    {
        foreach (var line in lines.Skip(2))
        {
            cancellationToken.ThrowIfCancellationRequested();
            var separator = line.IndexOf(':');
            if (separator <= 0)
                throw new InvalidDataException($"Missing interface name in {StatisticsPath}.");

            var interfaceId = line[..separator].Trim();
            var counters = line[(separator + 1)..].Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
            if (interfaceId.Length == 0 || counters.Length < 16)
                throw new InvalidDataException($"Invalid interface statistics in {StatisticsPath}.");

            long? ReadCounter(int index) =>
                long.TryParse(counters[index], NumberStyles.None, CultureInfo.InvariantCulture, out var value)
                    ? value : null;

            const int transmitOffset = 8;
            yield return new NetworkInterfaceMetrics(
                InterfaceId: interfaceId,
                ReceivedBytesPerSecond: null,
                SentBytesPerSecond: null,
                TotalReceivedBytes: ReadCounter(0),
                TotalSentBytes: ReadCounter(transmitOffset),
                ReceivedPackets: ReadCounter(1),
                SentPackets: ReadCounter(transmitOffset + 1),
                ReceivedErrors: ReadCounter(2),
                SentErrors: ReadCounter(transmitOffset + 2),
                ReceivedDroppedPackets: ReadCounter(3),
                SentDroppedPackets: ReadCounter(transmitOffset + 3));
        }
    }

    private static double? CalculateRate(long? previous, long? current, double elapsedSeconds)
    {
        // An interface reset can lower its cumulative byte counters between samples.
        if (previous is not long before || current is not long after || after < before || elapsedSeconds <= 0)
            return null;

        return (after - before) / elapsedSeconds;
    }
}
