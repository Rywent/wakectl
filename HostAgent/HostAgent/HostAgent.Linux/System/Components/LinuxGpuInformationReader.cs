using System.Globalization;
using HostAgent.Core.System.Components;
using HostAgent.Linux.Utils;

namespace HostAgent.Linux.System.Components;

public sealed class LinuxGpuInformationReader
{
    private const string PciDevicesPath = "/sys/bus/pci/devices";
    private const string DrmPath = "/sys/class/drm";
    private const string NvidiaModulePath = "/sys/module/nvidia";
    private const string AmdVendorId = "0x1002";
    private const string NvidiaVendorId = "0x10de";
    private const long BytesPerMebibyte = 1024 * 1024;

    public async Task<IReadOnlyList<GpuInformation>> GetGpuInformationAsync(CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var devices = await FindDevicesAsync(cancellationToken);
        var pciNames = devices.Count == 0 ? [] : await ReadPciNamesAsync(cancellationToken);
        var gpus = new Dictionary<string, GpuInformation>(StringComparer.OrdinalIgnoreCase);
        var hasNvidiaDriver = Directory.Exists(NvidiaModulePath);

        foreach (var (id, path) in devices)
        {
            cancellationToken.ThrowIfCancellationRequested();
            var vendorId = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(path, "vendor"), cancellationToken);
            hasNvidiaDriver |= vendorId == NvidiaVendorId;
            gpus[id] = await ReadDeviceAsync(id, path, vendorId, pciNames.GetValueOrDefault(id), cancellationToken);
        }

        if (hasNvidiaDriver)
            await AddNvidiaInformationAsync(gpus, cancellationToken);

        return gpus.Values.OrderBy(gpu => gpu.DeviceId, StringComparer.Ordinal).ToArray();
    }

    private static async Task<GpuInformation> ReadDeviceAsync(
        string id, string path, string? vendorId, (string? Vendor, string? Model) names,
        CancellationToken cancellationToken)
    {
        var model = names.Model;
        if (model is null && vendorId == AmdVendorId)
            model = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(path, "product_name"), cancellationToken);

        var vram = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(path, "mem_info_vram_total"), cancellationToken);
        var version = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(path, "driver/module/version"), cancellationToken);

        return new GpuInformation(
            DeviceId: id,
            Manufacturer: names.Vendor ?? ReadVendorName(vendorId),
            Model: model,
            VideoMemoryBytes: ParseMemory(vram, 1),
            DriverVersion: version);
    }

    private static async Task<Dictionary<string, string>> FindDevicesAsync(CancellationToken cancellationToken)
    {
        var devices = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);

        foreach (var devicePath in LinuxFiles.FindDirectories(PciDevicesPath, "*"))
        {
            var deviceClass = await LinuxFiles.ReadOptionalTextAsync(
                Path.Combine(devicePath, "class"), cancellationToken);
            if (deviceClass?.StartsWith("0x03", StringComparison.Ordinal) == true)
                devices[Path.GetFileName(devicePath)] = devicePath;
        }

        foreach (var card in LinuxFiles.FindDirectories(DrmPath, "card*"))
        {
            cancellationToken.ThrowIfCancellationRequested();
            var name = Path.GetFileName(card);
            if (!int.TryParse(name.AsSpan(4), NumberStyles.None, CultureInfo.InvariantCulture, out _))
                continue;

            try
            {
                var device = Directory.ResolveLinkTarget(Path.Combine(card, "device"), returnFinalTarget: true);
                if (device is not null)
                    devices.TryAdd(device.Name, device.FullName);
            }
            catch (Exception exception) when (exception is IOException or UnauthorizedAccessException)
            {
                // A DRM card can disappear while devices are being enumerated.
            }
        }

        return devices;
    }

    private static async Task<Dictionary<string, (string? Vendor, string? Model)>> ReadPciNamesAsync(
        CancellationToken cancellationToken)
    {
        var output = await LinuxCommand.ReadOutputAsync("lspci", ["-Dvmmnn"], cancellationToken);
        var names = new Dictionary<string, (string?, string?)>(StringComparer.OrdinalIgnoreCase);
        if (output is null)
            return names;

        foreach (var record in output.Split("\n\n", StringSplitOptions.RemoveEmptyEntries))
        {
            cancellationToken.ThrowIfCancellationRequested();
            var lines = record.Split('\n');
            var slot = GetPciField(lines, "Slot:");
            if (slot is not null)
                names[slot] = (GetPciField(lines, "Vendor:"), GetPciField(lines, "Device:"));
        }

        return names;
    }

    private static string? GetPciField(string[] lines, string prefix)
    {
        var line = Array.Find(lines, value => value.StartsWith(prefix, StringComparison.Ordinal));
        var value = line?[prefix.Length..].Trim();
        if (string.IsNullOrEmpty(value))
            return null;

        // lspci -nn appends the numeric ID after the descriptive name.
        if (value.Length >= 7 && value[^7..^5] == " [" && value[^1] == ']' &&
            ushort.TryParse(value.AsSpan(value.Length - 5, 4), NumberStyles.AllowHexSpecifier,
                CultureInfo.InvariantCulture, out _))
            return value[..^7];

        return value;
    }

    private static async Task AddNvidiaInformationAsync(
        Dictionary<string, GpuInformation> gpus, CancellationToken cancellationToken)
    {
        var output = await LinuxCommand.ReadOutputAsync("nvidia-smi",
            ["--query-gpu=pci.bus_id,name,memory.total,driver_version", "--format=csv,noheader,nounits"],
            cancellationToken);
        if (output is null)
            return;

        foreach (var line in output.Split('\n', StringSplitOptions.RemoveEmptyEntries))
        {
            cancellationToken.ThrowIfCancellationRequested();
            var fields = line.Split(',', StringSplitOptions.TrimEntries);
            if (fields.Length < 4 || fields[0] is "" or "N/A" or "[Not Supported]")
                continue;

            var id = fields[0];
            if (id.Length == 16 && id.StartsWith("0000", StringComparison.Ordinal))
                id = id[4..];
            id = id.ToLowerInvariant();

            gpus.TryGetValue(id, out var existing);
            gpus[id] = new GpuInformation(
                DeviceId: id,
                Manufacturer: existing?.Manufacturer ?? "NVIDIA",
                Model: AvailableValue(string.Join(", ", fields[1..^2]).Trim('"')) ?? existing?.Model,
                VideoMemoryBytes: ParseMemory(fields[^2], BytesPerMebibyte) ?? existing?.VideoMemoryBytes,
                DriverVersion: AvailableValue(fields[^1]) ?? existing?.DriverVersion);
        }
    }

    private static long? ParseMemory(string? text, long multiplier) =>
        long.TryParse(text, NumberStyles.None, CultureInfo.InvariantCulture, out var value) &&
        value > 0 && value <= long.MaxValue / multiplier ? value * multiplier : null;

    private static string? AvailableValue(string value) =>
        value is "" or "N/A" or "[Not Supported]" ? null : value;

    private static string? ReadVendorName(string? vendorId) => vendorId switch
    {
        AmdVendorId => "AMD",
        NvidiaVendorId => "NVIDIA",
        "0x8086" => "Intel",
        _ => null
    };
}
