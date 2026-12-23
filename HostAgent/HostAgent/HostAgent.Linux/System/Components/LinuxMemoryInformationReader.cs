using System.Globalization;
using HostAgent.Core.System.Components;
using HostAgent.Linux.Utils;

namespace HostAgent.Linux.System.Components;

public sealed class LinuxMemoryInformationReader
{
    public async Task<MemoryInformation> GetMemoryInformationAsync(CancellationToken cancellationToken)
    {
        var lines = await File.ReadAllLinesAsync(LinuxMemInfo.Path, cancellationToken);
        var totalBytes = LinuxMemInfo.ParseBytes(lines, "MemTotal");
        if (totalBytes is not long total || total <= 0)
            throw new InvalidDataException($"MemTotal is missing or invalid in {LinuxMemInfo.Path}.");

        var output = await LinuxCommand.ReadOutputAsync("dmidecode", ["--type", "17"], cancellationToken);
        var modules = output is null ? null : ParseModules(output, cancellationToken);
        return new MemoryInformation(
            TotalBytes: total,
            Type: modules?.Select(module => module.Type).Distinct().Take(2).ToArray() is [var type] ? type : null,
            DataRateMegatransfersPerSecond: modules?.Select(module => module.ConfiguredDataRateMegatransfersPerSecond)
                .Distinct().Take(2).ToArray() is [var rate] ? rate : null,
            ModuleCount: modules?.Count,
            Modules: modules);
    }

    private static IReadOnlyList<MemoryModuleInformation>? ParseModules(
        string output, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var modules = new List<MemoryModuleInformation>();

        foreach (var record in output.Split("\nHandle ", StringSplitOptions.RemoveEmptyEntries))
        {
            cancellationToken.ThrowIfCancellationRequested();
            var lines = record.Split('\n', StringSplitOptions.TrimEntries | StringSplitOptions.RemoveEmptyEntries);
            if (!lines.Contains("Memory Device", StringComparer.Ordinal))
                continue;

            var size = GetValue(lines, "Size:", allowUnknown: true);
            var type = GetValue(lines, "Type:");
            if (string.IsNullOrEmpty(size) || size == "No Module Installed" || type == "Logical non-volatile device")
                continue;

            var speed = GetValue(lines, "Configured Memory Speed:")
                ?? GetValue(lines, "Configured Clock Speed:");
            modules.Add(new MemoryModuleInformation(
                Slot: GetValue(lines, "Locator:"),
                CapacityBytes: ParseCapacity(size),
                Type: type,
                FormFactor: GetValue(lines, "Form Factor:"),
                Manufacturer: GetValue(lines, "Manufacturer:"),
                PartNumber: GetValue(lines, "Part Number:"),
                ConfiguredDataRateMegatransfersPerSecond: ParseDataRate(speed),
                RatedDataRateMegatransfersPerSecond: ParseDataRate(GetValue(lines, "Speed:"))));
        }

        return modules.Count > 0 ? modules : null;
    }

    private static string? GetValue(string[] lines, string prefix, bool allowUnknown = false)
    {
        var line = Array.Find(lines, value => value.StartsWith(prefix, StringComparison.Ordinal));
        var value = line?[prefix.Length..].Trim();
        return !allowUnknown && value is ("" or "Unknown" or "Other" or "<OUT OF SPEC>" or "Not Specified" or "Not Provided")
            ? null
            : value;
    }

    private static long? ParseCapacity(string value)
    {
        var parts = value.Split(' ', StringSplitOptions.RemoveEmptyEntries);
        if (parts.Length != 2 ||
            !long.TryParse(parts[0], NumberStyles.None, CultureInfo.InvariantCulture, out var size))
            return null;

        var multiplier = parts[1] switch
        {
            "KB" => 1L << 10,
            "MB" => 1L << 20,
            "GB" => 1L << 30,
            "TB" => 1L << 40,
            _ => 0
        };
        return size > 0 && multiplier > 0 && size <= long.MaxValue / multiplier ? size * multiplier : null;
    }

    private static long? ParseDataRate(string? value)
    {
        if (value is null || !value.EndsWith(" MT/s", StringComparison.Ordinal))
            return null;

        var number = value.AsSpan(0, value.Length - " MT/s".Length).TrimEnd();
        return long.TryParse(number, NumberStyles.None, CultureInfo.InvariantCulture, out var speed) && speed > 0
            ? speed
            : null;
    }
}
