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
        var (type, speed, count) = output is null ? default : ParseModules(output, cancellationToken);
        return new MemoryInformation(
            TotalBytes: total,
            Type: type,
            DataRateMegatransfersPerSecond: speed,
            ModuleCount: count);
    }

    private static (string? Type, long? DataRate, int? Count) ParseModules(
        string output, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var types = new HashSet<string?>(StringComparer.Ordinal);
        var rates = new HashSet<long?>();
        var moduleCount = 0;

        foreach (var record in output.Split("\nHandle ", StringSplitOptions.RemoveEmptyEntries))
        {
            cancellationToken.ThrowIfCancellationRequested();
            var lines = record.Split('\n', StringSplitOptions.TrimEntries | StringSplitOptions.RemoveEmptyEntries);
            if (!lines.Contains("Memory Device", StringComparer.Ordinal))
                continue;

            var size = GetValue(lines, "Size:");
            var type = GetValue(lines, "Type:");
            if (string.IsNullOrEmpty(size) || size == "No Module Installed" || type == "Logical non-volatile device")
                continue;

            moduleCount++;
            types.Add(type is null or "" or "Unknown" or "Other" or "<OUT OF SPEC>" ? null : type);

            var speed = GetValue(lines, "Configured Memory Speed:")
                ?? GetValue(lines, "Configured Clock Speed:");
            rates.Add(ParseDataRate(speed));
        }

        if (moduleCount == 0)
            return default;

        return (types.Count == 1 ? types.Single() : null, rates.Count == 1 ? rates.Single() : null, moduleCount);
    }

    private static string? GetValue(string[] lines, string prefix)
    {
        var line = Array.Find(lines, value => value.StartsWith(prefix, StringComparison.Ordinal));
        return line?[prefix.Length..].Trim();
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
