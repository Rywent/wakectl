namespace HostAgent.Linux.Utils;

internal sealed record LinuxPciDevice(string? ClassId, string? VendorId, string? Vendor, string? Model);

internal static class LinuxPci
{
    public static async Task<IReadOnlyDictionary<string, LinuxPciDevice>> ReadDevicesAsync(
        CancellationToken cancellationToken)
    {
        var output = await LinuxCommand.ReadOutputAsync("lspci", ["-Dvmmnn"], cancellationToken);
        var devices = new Dictionary<string, LinuxPciDevice>(StringComparer.OrdinalIgnoreCase);
        if (output is null)
            return devices;

        foreach (var record in output.Split("\n\n", StringSplitOptions.RemoveEmptyEntries))
        {
            cancellationToken.ThrowIfCancellationRequested();
            var lines = record.Split('\n');
            var slot = GetField(lines, "Slot:");
            if (slot is null)
                continue;

            var vendor = GetField(lines, "Vendor:");
            devices[slot] = new LinuxPciDevice(
                ClassId: GetId(GetField(lines, "Class:")),
                VendorId: GetId(vendor),
                Vendor: WithoutId(vendor),
                Model: WithoutId(GetField(lines, "Device:")));
        }

        return devices;
    }

    private static string? GetField(string[] lines, string prefix)
    {
        var line = Array.Find(lines, value => value.StartsWith(prefix, StringComparison.Ordinal));
        var value = line?[prefix.Length..].Trim();
        return string.IsNullOrEmpty(value) ? null : value;
    }

    private static string? GetId(string? value) =>
        value is { Length: >= 6 } && value[^6] == '[' && value[^1] == ']' &&
        value[^5..^1].All(Uri.IsHexDigit) ? value[^5..^1] : null;

    private static string? WithoutId(string? value)
    {
        if (value is null || GetId(value) is null)
            return value;

        return value.Length > 6 ? value[..^6].TrimEnd() : null;
    }
}
