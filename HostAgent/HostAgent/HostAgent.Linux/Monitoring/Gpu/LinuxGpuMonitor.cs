using System.Globalization;
using HostAgent.Core.Monitoring.Gpu;
using HostAgent.Linux.Utils;

namespace HostAgent.Linux.Monitoring.Gpu;

public sealed class LinuxGpuMonitor : IGpuMonitor
{
    private const string DrmPath = "/sys/class/drm";
    private const string NvidiaModulePath = "/sys/module/nvidia";
    private const string AmdVendorId = "0x1002";
    private const string IntelVendorId = "0x8086";
    private const string NvidiaVendorId = "0x10de";
    private const double MicrowattsPerWatt = 1_000_000;

    public async Task<IReadOnlyList<GpuMetrics>> GetMetricsAsync(CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();

        var cards = new Dictionary<string, (string CardPath, string DevicePath, string? Vendor)>(
            StringComparer.OrdinalIgnoreCase);
        var hasNvidiaDriver = Directory.Exists(NvidiaModulePath);

        foreach (var cardPath in LinuxFiles.FindDirectories(DrmPath, "card*"))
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

            var vendor = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(devicePath, "vendor"), cancellationToken);
            hasNvidiaDriver |= vendor == NvidiaVendorId;

            cards.TryAdd(device.Name, (cardPath, device.FullName, vendor));
        }

        var cardMetrics = cards.Select(card => card.Value.Vendor switch
        {
            AmdVendorId => ReadAmdMetricsAsync(card.Value.DevicePath, card.Key, cancellationToken),
            IntelVendorId => IntelGpuMetrics.ReadAsync(card.Value.CardPath, card.Value.DevicePath, card.Key,
                ResolveDevice(Path.Combine(card.Value.DevicePath, "driver"))?.Name, cancellationToken),
            _ => ReadGenericMetricsAsync(card.Value.DevicePath, card.Key, cancellationToken)
        }).ToArray();
        var readings = (await Task.WhenAll(cardMetrics))
            .ToDictionary(metrics => metrics.DeviceId, StringComparer.OrdinalIgnoreCase);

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
        var usage = await LinuxFiles.ReadUnsignedAsync(Path.Combine(devicePath, "gpu_busy_percent"), cancellationToken);
        var totalVram = await LinuxFiles.ReadUnsignedAsync(Path.Combine(devicePath, "mem_info_vram_total"), cancellationToken);
        var usedVram = await LinuxFiles.ReadUnsignedAsync(Path.Combine(devicePath, "mem_info_vram_used"), cancellationToken);

        long? coreClock = null;
        long? memoryClock = null;
        long? powerMicrowatts = null;
        long? fanRpm = null;
        cancellationToken.ThrowIfCancellationRequested();
        foreach (var hwmonPath in LinuxFiles.FindDirectories(Path.Combine(devicePath, "hwmon"), "hwmon*"))
        {
            if (await LinuxFiles.ReadOptionalTextAsync(Path.Combine(hwmonPath, "name"), cancellationToken) != "amdgpu")
                continue;

            coreClock = await LinuxFiles.ReadUnsignedAsync(Path.Combine(hwmonPath, "freq1_input"), cancellationToken);
            memoryClock = await LinuxFiles.ReadUnsignedAsync(Path.Combine(hwmonPath, "freq2_input"), cancellationToken);
            powerMicrowatts = await LinuxFiles.ReadUnsignedAsync(Path.Combine(hwmonPath, "power1_input"), cancellationToken)
                ?? await LinuxFiles.ReadUnsignedAsync(Path.Combine(hwmonPath, "power1_average"), cancellationToken);
            fanRpm = await LinuxFiles.ReadUnsignedAsync(Path.Combine(hwmonPath, "fan1_input"), cancellationToken);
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

    private static async Task<GpuMetrics> ReadGenericMetricsAsync(
        string devicePath, string deviceId, CancellationToken cancellationToken)
    {
        var clocks = LinuxFiles.FindDirectories(Path.Combine(devicePath, "devfreq"), "*");
        var frequency = clocks is [var clock]
            ? await LinuxFiles.ReadUnsignedAsync(Path.Combine(clock, "cur_freq"), cancellationToken)
            : null;

        return new GpuMetrics(DateTimeOffset.UtcNow, deviceId, null, null, null, frequency, null, null, null);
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
}
