using System.Globalization;
using HostAgent.Core.Monitoring.Cpu;

namespace HostAgent.Linux.Monitoring.Cpu;

public sealed class LinuxCpuMonitor : ICpuMonitor
{
    private const string StatisticsPath = "/proc/stat";
    private const string CpuDevicesPath = "/sys/devices/system/cpu";
    private const string CpuLabel = "cpu";
    private static readonly TimeSpan SampleInterval = TimeSpan.FromMilliseconds(500);

    public async Task<CpuMetrics> GetMetricsAsync(CancellationToken cancellationToken)
    {
        var firstLines = await File.ReadAllLinesAsync(StatisticsPath, cancellationToken);
        await Task.Delay(SampleInterval, cancellationToken);
        var secondLines = await File.ReadAllLinesAsync(StatisticsPath, cancellationToken);
        var timestamp = DateTimeOffset.UtcNow;

        var first = ParseSnapshot(firstLines, cancellationToken);
        var second = ParseSnapshot(secondLines, cancellationToken);
        var logicalProcessors = new List<LogicalProcessorMetrics>(second.LogicalProcessors.Count);

        foreach (var (index, after) in second.LogicalProcessors.OrderBy(cpu => cpu.Key))
        {
            cancellationToken.ThrowIfCancellationRequested();
            if (!first.LogicalProcessors.TryGetValue(index, out var before))
                continue;

            var frequencyHz = await ReadCurrentFrequencyHzAsync(index, cancellationToken);
            logicalProcessors.Add(new LogicalProcessorMetrics(
                Index: index,
                UsagePercent: CalculateUsage(before, after),
                CurrentFrequencyHz: frequencyHz));
        }

        var averageFrequencyHz = logicalProcessors.Average(cpu => (double?)cpu.CurrentFrequencyHz);
        return new CpuMetrics(
            Timestamp: timestamp,
            UsagePercent: CalculateUsage(first.Aggregate, second.Aggregate),
            CurrentFrequencyHz: (long?)averageFrequencyHz,
            LogicalProcessors: logicalProcessors);
    }

    private static double CalculateUsage(CpuTimes before, CpuTimes after)
    {
        var deltaBusy = after.Busy - before.Busy;
        var deltaIdle = after.Idle - before.Idle;
        if (deltaBusy < 0 || deltaIdle < 0)
            return 0;

        // Linux can report a decrease in iowait between snapshots.
        var deltaIoWait = Math.Max(0, after.IoWait - before.IoWait);
        var deltaTotal = deltaBusy + deltaIdle + deltaIoWait;
        return deltaTotal == 0 ? 0 : 100.0 * deltaBusy / deltaTotal;
    }

    private static (CpuTimes Aggregate, Dictionary<int, CpuTimes> LogicalProcessors) ParseSnapshot(
        string[] lines, CancellationToken cancellationToken)
    {
        CpuTimes? aggregate = null;
        var logicalProcessors = new Dictionary<int, CpuTimes>();

        foreach (var line in lines)
        {
            cancellationToken.ThrowIfCancellationRequested();
            if (!line.StartsWith(CpuLabel, StringComparison.Ordinal))
                break;

            var parts = line.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
            var label = parts[0];
            if (label == CpuLabel)
            {
                aggregate = ParseCpuTimes(parts);
            }
            else if (int.TryParse(label.AsSpan(CpuLabel.Length), NumberStyles.None,
                         CultureInfo.InvariantCulture, out var index))
            {
                logicalProcessors.Add(index, ParseCpuTimes(parts));
            }
        }

        if (aggregate is not CpuTimes aggregateTimes)
            throw new InvalidDataException($"Missing aggregate CPU counters in {StatisticsPath}.");

        return (aggregateTimes, logicalProcessors);
    }

    private static CpuTimes ParseCpuTimes(string[] parts)
    {
        if (parts.Length < 9)
            throw new InvalidDataException($"Missing CPU counters for {parts[0]} in {StatisticsPath}.");

        long ReadCounter(int column)
        {
            if (!long.TryParse(parts[column], NumberStyles.None, CultureInfo.InvariantCulture, out var value))
                throw new InvalidDataException($"Invalid CPU counter for {parts[0]} in {StatisticsPath}.");

            return value;
        }

        var user = ReadCounter(1);
        var nice = ReadCounter(2);
        var system = ReadCounter(3);
        var idle = ReadCounter(4);
        var ioWait = ReadCounter(5);
        var irq = ReadCounter(6);
        var softIrq = ReadCounter(7);
        var steal = ReadCounter(8);

        // The user and nice counters already include guest CPU time.
        return new CpuTimes(user + nice + system + irq + softIrq + steal, idle, ioWait);
    }

    private static async Task<long?> ReadCurrentFrequencyHzAsync(int index, CancellationToken cancellationToken)
    {
        var cpuDirectory = CpuLabel + index.ToString(CultureInfo.InvariantCulture);
        var frequencyDirectory = Path.Combine(CpuDevicesPath, cpuDirectory, "cpufreq");
        return await ReadFrequencyHzAsync(Path.Combine(frequencyDirectory, "cpuinfo_cur_freq"), cancellationToken)
            ?? await ReadFrequencyHzAsync(Path.Combine(frequencyDirectory, "scaling_cur_freq"), cancellationToken);
    }

    private static async Task<long?> ReadFrequencyHzAsync(string path, CancellationToken cancellationToken)
    {
        try
        {
            var value = await File.ReadAllTextAsync(path, cancellationToken);
            if (int.TryParse(value.AsSpan().Trim(), NumberStyles.None, CultureInfo.InvariantCulture,
                    out var kilohertz) && kilohertz > 0)
                return kilohertz * 1_000L;

            return null;
        }
        catch (IOException)
        {
            return null;
        }
        catch (UnauthorizedAccessException)
        {
            return null;
        }
    }

    private readonly record struct CpuTimes(long Busy, long Idle, long IoWait);
}
