using System.Globalization;

namespace HostAgent.Linux.Utils;

internal static class LinuxMemInfo
{
    public const string Path = "/proc/meminfo";
    private const int BytesPerKibibyte = 1024;

    public static long? ParseBytes(string[] lines, string key)
    {
        var prefix = key + ":";
        var line = Array.Find(lines, value => value.StartsWith(prefix, StringComparison.Ordinal));
        if (line is null)
            return null;

        var parts = line[prefix.Length..].Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
        if (parts.Length != 2 || parts[1] != "kB" ||
            !long.TryParse(parts[0], NumberStyles.None, CultureInfo.InvariantCulture, out var kilobytes))
            return null;

        return checked(kilobytes * BytesPerKibibyte);
    }
}
