using System.ComponentModel;
using System.Diagnostics;
using System.Globalization;
using HostAgent.Core.Monitoring.Gpu;

namespace HostAgent.Linux.Monitoring.Gpu;

internal static class NvidiaGpuMetrics
{
    private const string Query =
        "pci.bus_id,utilization.gpu,memory.total,memory.used,clocks.current.graphics,clocks.current.memory,power.draw";
    private const long BytesPerMebibyte = 1_024 * 1_024;
    private const long HertzPerMegahertz = 1_000_000;
    private static readonly TimeSpan QueryTimeout = TimeSpan.FromSeconds(3);

    public static async Task<IReadOnlyList<GpuMetrics>> ReadAsync(CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var startInfo = new ProcessStartInfo
        {
            FileName = "nvidia-smi",
            UseShellExecute = false,
            RedirectStandardOutput = true,
            RedirectStandardError = true
        };
        startInfo.ArgumentList.Add($"--query-gpu={Query}");
        startInfo.ArgumentList.Add("--format=csv,noheader,nounits");
        startInfo.Environment["LC_ALL"] = "C";

        using var process = new Process { StartInfo = startInfo };
        try
        {
            if (!process.Start())
                return [];
        }
        catch (Win32Exception)
        {
            return [];
        }

        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        timeout.CancelAfter(QueryTimeout);

        try
        {
            var output = process.StandardOutput.ReadToEndAsync(timeout.Token);
            var errors = process.StandardError.ReadToEndAsync(timeout.Token);
            await Task.WhenAll(output, errors, process.WaitForExitAsync(timeout.Token));

            if (process.ExitCode != 0)
                return [];

            var readings = ParseOutput(await output, DateTimeOffset.UtcNow);
            // nvidia-smi reports fan speed as a percentage. NVML provides RPM.
            NvidiaFanSpeed.AddReadings(readings, cancellationToken);
            return readings;
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
        {
            return [];
        }
        finally
        {
            try
            {
                if (!process.HasExited)
                    process.Kill();
            }
            catch (InvalidOperationException)
            {
                // The command can exit between HasExited and Kill.
            }
        }
    }

    private static List<GpuMetrics> ParseOutput(string output, DateTimeOffset timestamp)
    {
        var readings = new List<GpuMetrics>();
        using var reader = new StringReader(output);
        while (reader.ReadLine() is { } line)
        {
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
