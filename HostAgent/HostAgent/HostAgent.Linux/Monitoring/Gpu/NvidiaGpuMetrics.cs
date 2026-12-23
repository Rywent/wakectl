using System.Globalization;
using HostAgent.Core.Monitoring.Gpu;
using HostAgent.Linux.Utils;

namespace HostAgent.Linux.Monitoring.Gpu;

internal static class NvidiaGpuMetrics
{
    private const string Query =
        "pci.bus_id,utilization.gpu,memory.total,memory.used,clocks.current.graphics,clocks.current.memory,power.draw";
    private const long BytesPerMebibyte = 1_024 * 1_024;
    private const long HertzPerMegahertz = 1_000_000;
    public static async Task<IReadOnlyList<GpuMetrics>> ReadAsync(CancellationToken cancellationToken)
    {
        var output = await LinuxCommand.ReadOutputAsync("nvidia-smi",
            [$"--query-gpu={Query}", "--format=csv,noheader,nounits"], cancellationToken);
        if (output is null)
            return [];

        var readings = ParseOutput(output, DateTimeOffset.UtcNow, cancellationToken);
        // nvidia-smi reports fan speed as a percentage. NVML provides RPM.
        NvidiaFanSpeed.AddReadings(readings, cancellationToken);
        return readings;
    }

    private static List<GpuMetrics> ParseOutput(
        string output, DateTimeOffset timestamp, CancellationToken cancellationToken)
    {
        var readings = new List<GpuMetrics>();
        using var reader = new StringReader(output);
        while (reader.ReadLine() is { } line)
        {
            cancellationToken.ThrowIfCancellationRequested();
            var fields = line.Split(',', StringSplitOptions.TrimEntries);
            if (fields.Length != 7 || fields[0].Length == 0)
                continue;

            // nvidia-smi pads the PCI domain to eight digits, while Linux sysfs normally uses four.
            var deviceId = fields[0].Length == 16 && fields[0].StartsWith("0000", StringComparison.Ordinal)
                ? fields[0][4..]
                : fields[0];
            var usage = ParseScaledInteger(fields[1], 1);
            var hasPower = double.TryParse(fields[6], NumberStyles.AllowDecimalPoint,
                CultureInfo.InvariantCulture, out var powerWatts) && double.IsFinite(powerWatts);

            readings.Add(new GpuMetrics(
                Timestamp: timestamp,
                DeviceId: deviceId.ToLowerInvariant(),
                UsagePercent: usage is <= 100 ? usage : null,
                VideoMemoryTotalBytes: ParseScaledInteger(fields[2], BytesPerMebibyte),
                VideoMemoryUsedBytes: ParseScaledInteger(fields[3], BytesPerMebibyte),
                CoreFrequencyHz: ParseScaledInteger(fields[4], HertzPerMegahertz),
                MemoryFrequencyHz: ParseScaledInteger(fields[5], HertzPerMegahertz),
                PowerWatts: hasPower ? powerWatts : null,
                FanSpeedRpm: null));
        }

        return readings;
    }

    private static long? ParseScaledInteger(string value, long multiplier)
    {
        if (!long.TryParse(value, NumberStyles.None, CultureInfo.InvariantCulture, out var number) ||
            number > long.MaxValue / multiplier)
            return null;

        return number * multiplier;
    }
}
