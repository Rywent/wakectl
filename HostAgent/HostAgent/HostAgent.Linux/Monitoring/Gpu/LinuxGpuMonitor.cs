using System.Globalization;
using HostAgent.Core.Monitoring.Gpu;

namespace HostAgent.Linux.Monitoring.Gpu;

public sealed class LinuxGpuMonitor : IGpuMonitor
{
    private const string DrmPath = "/sys/class/drm";
    private const string NvidiaModulePath = "/sys/module/nvidia";
    private const string AmdVendorId = "0x1002";
    private const string NvidiaVendorId = "0x10de";
    private const double MicrowattsPerWatt = 1_000_000;

    public async Task<IReadOnlyList<GpuMetrics>> GetMetricsAsync(CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();

        var readings = new Dictionary<string, GpuMetrics>(StringComparer.OrdinalIgnoreCase);
        var hasNvidiaDriver = Directory.Exists(NvidiaModulePath);

        foreach (var cardPath in FindDirectories(DrmPath, "card*"))
        {
            cancellationToken.ThrowIfCancellationRequested();
            var cardName = Path.GetFileName(cardPath);
            // DRM also exposes connector entries such as card1-DP-1.
            if (!int.TryParse(cardName.AsSpan(4), NumberStyles.None, CultureInfo.InvariantCulture, out _))
                continue;

            var devicePath = Path.Combine(cardPath, "device");
            var device = ResolveDevice(devicePath);
            if (device is null)
                continue;

            var vendor = await ReadAttributeAsync(devicePath, "vendor", cancellationToken);
            hasNvidiaDriver |= vendor == NvidiaVendorId;

            readings[device.Name] = vendor == AmdVendorId
                ? await ReadAmdMetricsAsync(devicePath, device.Name, cancellationToken)
                : new GpuMetrics(DateTimeOffset.UtcNow, device.Name, null, null, null, null, null, null, null);
        }

        if (hasNvidiaDriver)
        {
            foreach (var metrics in await NvidiaGpuMetrics.ReadAsync(cancellationToken))
                readings[metrics.DeviceId] = metrics;
        }

        return readings.Values.OrderBy(metrics => metrics.DeviceId, StringComparer.Ordinal).ToArray();
    }

    private static async Task<GpuMetrics> ReadAmdMetricsAsync(
        string devicePath, string deviceId, CancellationToken cancellationToken)
    {
        var usage = await ReadUnsignedAsync(devicePath, "gpu_busy_percent", cancellationToken);
        var totalVram = await ReadUnsignedAsync(devicePath, "mem_info_vram_total", cancellationToken);
        var usedVram = await ReadUnsignedAsync(devicePath, "mem_info_vram_used", cancellationToken);

        long? coreClock = null;
        long? memoryClock = null;
        long? powerMicrowatts = null;
        long? fanRpm = null;
        foreach (var hwmonPath in FindDirectories(Path.Combine(devicePath, "hwmon"), "hwmon*"))
        {
            if (await ReadAttributeAsync(hwmonPath, "name", cancellationToken) != "amdgpu")
                continue;

            coreClock = await ReadUnsignedAsync(hwmonPath, "freq1_input", cancellationToken);
            memoryClock = await ReadUnsignedAsync(hwmonPath, "freq2_input", cancellationToken);
            powerMicrowatts = await ReadUnsignedAsync(hwmonPath, "power1_input", cancellationToken)
                ?? await ReadUnsignedAsync(hwmonPath, "power1_average", cancellationToken);
            fanRpm = await ReadUnsignedAsync(hwmonPath, "fan1_input", cancellationToken);
            break;
        }

        return new GpuMetrics(
            Timestamp: DateTimeOffset.UtcNow,
            DeviceId: deviceId,
            UsagePercent: usage is <= 100 ? usage : null,
            VideoMemoryTotalBytes: totalVram,
            VideoMemoryUsedBytes: usedVram,
            CoreFrequencyHz: coreClock,
            MemoryFrequencyHz: memoryClock,
            PowerWatts: powerMicrowatts / MicrowattsPerWatt,
            FanSpeedRpm: fanRpm is <= int.MaxValue ? (int?)fanRpm : null);
    }

    private static string[] FindDirectories(string path, string pattern)
    {
        try
        {
            return Directory.GetDirectories(path, pattern);
        }
        catch (IOException)
        {
            return [];
        }
        catch (UnauthorizedAccessException)
        {
            return [];
        }
    }

    private static FileSystemInfo? ResolveDevice(string path)
    {
        try
        {
            return Directory.ResolveLinkTarget(path, returnFinalTarget: true);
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

    private static async Task<long?> ReadUnsignedAsync(
        string path, string attribute, CancellationToken cancellationToken)
    {
        var value = await ReadAttributeAsync(path, attribute, cancellationToken);
        return long.TryParse(value, NumberStyles.None, CultureInfo.InvariantCulture, out var number) ? number : null;
    }

    private static async Task<string?> ReadAttributeAsync(
        string path, string attribute, CancellationToken cancellationToken)
    {
        try
        {
            return (await File.ReadAllTextAsync(Path.Combine(path, attribute), cancellationToken)).Trim();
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
}
