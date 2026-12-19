using System.Globalization;
using System.Text.Json;
using HostAgent.Core.System.Components;
using HostAgent.Linux.Utils;

namespace HostAgent.Linux.System.Components;

public sealed class LinuxDiskInformationReader
{
    private const string BlockDevicesPath = "/sys/block";
    private const long BytesPerSector = 512;

    public async Task<IReadOnlyList<DiskInformation>> GetDiskInformationAsync(CancellationToken cancellationToken)
    {
        var output = await LinuxCommand.ReadOutputAsync("lsblk",
            ["--json", "--bytes", "--list", "--nodeps", "--output", "KNAME,NAME,TYPE,SIZE,MODEL,ROTA,TRAN"],
            cancellationToken);

        if (output is not null)
        {
            try
            {
                return ParseDevices(output, cancellationToken);
            }
            catch (JsonException)
            {
                // Keep sysfs inventory available if lsblk returns an unsupported output format.
            }
        }

        return await ReadSysfsDisksAsync(cancellationToken);
    }

    private static IReadOnlyList<DiskInformation> ParseDevices(string output, CancellationToken cancellationToken)
    {
        using var document = JsonDocument.Parse(output);
        if (document.RootElement.ValueKind != JsonValueKind.Object ||
            !document.RootElement.TryGetProperty("blockdevices", out var devices) || devices.ValueKind != JsonValueKind.Array)
            throw new JsonException("Missing lsblk block device list.");

        var disks = new List<DiskInformation>();
        foreach (var device in devices.EnumerateArray())
        {
            cancellationToken.ThrowIfCancellationRequested();
            var id = ReadString(device, "kname");
            var type = ReadString(device, "type");
            if (id is null || type is not ("disk" or "rom"))
                continue;

            var rotation = device.TryGetProperty("rota", out var rota) ? rota.ValueKind : JsonValueKind.Null;
            var rotational = rotation switch
            {
                JsonValueKind.True => "1",
                JsonValueKind.False => "0",
                _ => ReadString(device, "rota")
            };
            long? capacity = device.TryGetProperty("size", out var size) && size.ValueKind == JsonValueKind.Number &&
                size.TryGetInt64(out var bytes) && bytes >= 0 ? bytes : null;
            capacity ??= ParseNonNegative(ReadString(device, "size"));

            disks.Add(new DiskInformation(
                DeviceId: id,
                Name: ReadString(device, "name") ?? id,
                Model: ReadString(device, "model"),
                MediaType: GetMediaType(id, type, rotational),
                CapacityBytes: capacity,
                InterfaceType: ReadString(device, "tran")));
        }

        return disks;
    }

    private static async Task<IReadOnlyList<DiskInformation>> ReadSysfsDisksAsync(CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var disks = new List<DiskInformation>();
        foreach (var path in LinuxFiles.FindDirectories(BlockDevicesPath, "*"))
        {
            cancellationToken.ThrowIfCancellationRequested();
            var id = Path.GetFileName(path);
            if (!Directory.Exists(Path.Combine(path, "device")) && !id.StartsWith("zram", StringComparison.Ordinal))
                continue;

            var sectors = ParseNonNegative(await LinuxFiles.ReadOptionalTextAsync(
                Path.Combine(path, "size"), cancellationToken));
            var type = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(path, "device/type"), cancellationToken);
            var model = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(path, "device/model"), cancellationToken)
                ?? await LinuxFiles.ReadOptionalTextAsync(Path.Combine(path, "device/name"), cancellationToken);
            var rotational = await LinuxFiles.ReadOptionalTextAsync(Path.Combine(path, "queue/rotational"), cancellationToken);

            disks.Add(new DiskInformation(
                DeviceId: id,
                Name: id,
                Model: model,
                MediaType: GetMediaType(id, type == "5" ? "rom" : "disk", rotational),
                CapacityBytes: sectors is <= long.MaxValue / BytesPerSector ? sectors * BytesPerSector : null,
                InterfaceType: null));
        }

        return disks;
    }

    private static string? ReadString(JsonElement device, string key) =>
        device.ValueKind == JsonValueKind.Object && device.TryGetProperty(key, out var property) &&
        property.ValueKind == JsonValueKind.String && property.GetString()?.Trim() is { Length: > 0 } value
            ? value
            : null;

    private static long? ParseNonNegative(string? text) =>
        long.TryParse(text, NumberStyles.None, CultureInfo.InvariantCulture, out var value) ? value : null;

    private static string? GetMediaType(string id, string type, string? rotational)
    {
        if (id.StartsWith("zram", StringComparison.Ordinal))
            return "RAM";
        if (type == "rom")
            return "Optical";

        return rotational switch
        {
            "1" => "HDD",
            "0" => "Solid-state",
            _ => null
        };
    }
}
