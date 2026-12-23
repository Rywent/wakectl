using System.Text.Json;
using HostAgent.Core.Monitoring.Gpu;
using HostAgent.Linux.Utils;

namespace HostAgent.Linux.Monitoring.Gpu;

internal static class IntelGpuMetrics
{
    private const long HertzPerMegahertz = 1_000_000;

    public static async Task<GpuMetrics> ReadAsync(
        string cardPath, string devicePath, string deviceId, string? driver, CancellationToken cancellationToken)
    {
        long? clock = null;
        double? busiestEngine = null;
        double? power = null;

        if (driver == "i915")
        {
            clock = await LinuxFiles.ReadUnsignedAsync(Path.Combine(cardPath, "gt/gt0/rps_act_freq_mhz"), cancellationToken)
                ?? await LinuxFiles.ReadUnsignedAsync(Path.Combine(cardPath, "gt_act_freq_mhz"), cancellationToken);
            var output = await LinuxCommand.ReadOutputAsync("intel_gpu_top",
                ["-J", "-p", "-s", "250", "-n", "2", "-d", $"sys:{devicePath}"], cancellationToken);
            (busiestEngine, power) = ReadSample(output);
        }
        else if (driver == "xe")
        {
            clock = await LinuxFiles.ReadUnsignedAsync(
                Path.Combine(devicePath, "tile0/gt0/freq0/act_freq"), cancellationToken);
        }

        return new GpuMetrics(
            Timestamp: DateTimeOffset.UtcNow,
            DeviceId: deviceId,
            UsagePercent: null,
            VideoMemoryTotalBytes: null,
            VideoMemoryUsedBytes: null,
            CoreFrequencyHz: clock is <= long.MaxValue / HertzPerMegahertz ? clock * HertzPerMegahertz : null,
            MemoryFrequencyHz: null,
            PowerWatts: power,
            FanSpeedRpm: null,
            BusiestEngineUsagePercent: busiestEngine);
    }

    private static (double? BusiestEngine, double? Power) ReadSample(string? output)
    {
        if (string.IsNullOrWhiteSpace(output))
            return default;

        try
        {
            using var json = JsonDocument.Parse(output);
            var sample = json.RootElement;
            if (sample.ValueKind == JsonValueKind.Array)
            {
                var count = sample.GetArrayLength();
                if (count == 0)
                    return default;
                sample = sample[count - 1];
            }

            double? busiest = null;
            if (sample.ValueKind != JsonValueKind.Object)
                return default;

            if (sample.TryGetProperty("engines", out var engines) && engines.ValueKind == JsonValueKind.Object)
            {
                foreach (var engine in engines.EnumerateObject())
                {
                    if (ReadNumber(engine.Value, "busy") is double busy && busy is >= 0 and <= 100)
                        busiest = Math.Max(busiest ?? 0, busy);
                }
            }

            var power = sample.TryGetProperty("power", out var powers) ? ReadNumber(powers, "GPU") : null;
            return (busiest, power is >= 0 ? power : null);
        }
        catch (JsonException)
        {
            return default;
        }
    }

    private static double? ReadNumber(JsonElement parent, string property) =>
        parent.ValueKind == JsonValueKind.Object && parent.TryGetProperty(property, out var value) &&
        value.ValueKind == JsonValueKind.Number && value.TryGetDouble(out var number) && double.IsFinite(number)
            ? number : null;
}
